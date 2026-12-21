"""Two isolated Home Assistant processes, one packaged integration and synthetic devices."""
import asyncio
from contextlib import contextmanager
from io import BytesIO
import json
import multiprocessing
from pathlib import Path
import secrets
import ssl
import tempfile
from unittest.mock import patch
from zipfile import ZipFile

import aiohttp
import segno
from live_home import COMPONENT, ROOT, instance, integration


async def serve(pipe, minutes):
    with tempfile.TemporaryDirectory() as directory:
        root=Path(directory)
        _,archive=integration(ROOT)
        with ZipFile(BytesIO(archive)) as bundle:
            bundle.extractall(root/COMPONENT)
        async with instance(root) as (hass,admin,ca,port):
            helper=next(u for u in await hass.auth.async_get_users() if u.name=="Test Guest")
            origin=f"https://127.0.0.1:{port}"
            await admin("child",name="Demo",profile="Young Kids",overrides={"weekday":minutes})
            pipe.send((origin,ca.cert_pem.bytes()))
            while True:
                command=await asyncio.to_thread(pipe.recv)
                if command is None:
                    return
                op,args=command
                if op=="delegate":
                    pipe.send(await admin("permissions",user=helper.id,rights=["manage","unlock"]))
                elif op=="deactivate":
                    await hass.auth.async_deactivate_user(helper)
                    pipe.send(not helper.is_active)
                elif op=="pair":
                    # Use the actual one-time payload generated for this household, in memory only.
                    payload=[]
                    make=segno.make
                    def capture(raw,**kwargs):
                        payload.append(json.loads(raw)["ticket"])
                        return make(raw,**kwargs)
                    with patch.object(segno,"make",capture):
                        await admin("pair",child="Demo",hosts=[origin])
                    ticket,=payload
                    pipe.send(ticket)
                else:
                    pipe.send(await admin(op,**args))


def worker(pipe,minutes):
    try:
        asyncio.run(serve(pipe,minutes))
    finally:
        pipe.close()


@contextmanager
def household(minutes):
    ctx=multiprocessing.get_context("spawn")
    parent,child=ctx.Pipe()
    process=ctx.Process(target=worker,args=(child,minutes))
    process.start()
    child.close()
    def receive():
        if not parent.poll(90):
            raise TimeoutError("Isolated household did not respond")
        return parent.recv()
    def admin(op,**args):
        parent.send((op,args))
        return receive()
    try:
        origin,ca=receive()
        trust=ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        trust.load_verify_locations(cadata=ca.decode())
        async def phone(client,device,key,body=None,expected=200):
            headers={"X-Device":device,"X-Device-Proof":key}
            async with client.post(origin+"/api/kids_phone/sync",ssl=trust,headers=headers,
                                   json=body or {},allow_redirects=False) as reply:
                assert reply.status==expected
                if expected==200:
                    return await reply.json()
        yield admin,phone
    finally:
        try:
            if process.is_alive():
                parent.send(None)
        finally:
            parent.close()
            process.join(30)
            if process.is_alive():
                process.terminate()
                process.join()
    assert process.exitcode==0


async def exercise():
    with household(25) as (left,first), household(40) as (right,second):
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=10)) as client:
            async def enroll(admin,phone,other,device,key):
                ticket={"ticket":admin("pair")}
                await other(client,device,key,ticket,403)
                pending=await phone(client,device,key,ticket)
                assert pending["pending"] and "policy" not in pending
                assert admin("confirm",device=device,confirmation=pending["confirmation"])["ok"]

            shared_id,extra_id=secrets.token_hex(16),secrets.token_hex(16)
            a,b,extra=(secrets.token_hex(32) for _ in range(3))
            await enroll(left,first,second,shared_id,a)
            await enroll(left,first,second,extra_id,extra)
            await enroll(right,second,first,shared_id,b)
            await first(client,shared_id,b,expected=403)
            await second(client,shared_id,a,expected=403)
            assert set(left("read")["devices"])=={shared_id,extra_id}
            assert set(right("read")["devices"])=={shared_id}

            async def limits():
                results=await asyncio.gather(first(client,shared_id,a),first(client,extra_id,extra),
                                             second(client,shared_id,b))
                return [r["policy"]["weekday"] for r in results]
            assert await limits()==[25,25,40]
            left("child",name="Demo",profile="Young Kids",overrides={"weekday":15})
            assert await limits()==[15,15,40]
            # Even matching device and request IDs must use each server's own decision.
            request=secrets.token_hex(16)
            ask={"request":request,"kind":"unlock"}
            assert (await first(client,shared_id,a,ask))["decision"]["state"]=="pending"
            assert request not in right("read")["requests"]
            assert (await second(client,shared_id,b,ask))["decision"]["state"]=="pending"
            left("decision",id=request,approve=True,minutes=1)
            right("decision",id=request,approve=False)
            assert (await first(client,shared_id,a,ask))["decision"]["state"]=="approved"
            assert (await second(client,shared_id,b,ask))["decision"]["state"]=="denied"
            await first(client,extra_id,extra,ask,403)
            assert left("delegate")["ok"]
            pending=[]
            for kind in ("unlock","time"):
                body={"request":secrets.token_hex(16),"kind":kind}
                assert (await first(client,extra_id,extra,body))["decision"]["state"]=="pending"
                assert left("decision",as_guest=True,id=body["request"],approve=True,minutes=1)["ok"]
                pending.append(body)
            assert left("deactivate")
            for body in pending:
                reply=await first(client,extra_id,extra,body)
                assert "timeGrant" not in reply and "issuer" not in reply["decision"]
                assert reply["decision"]["state"]=="expired"
            assert (await first(client,shared_id,a,ask))["decision"]["state"]=="approved"
            print("PASS native account deactivation before unlock and extra time delivery")
            left("revoke",device=shared_id)
            await first(client,shared_id,a,expected=403)
            assert (await first(client,extra_id,extra))["policy"]["weekday"]==15
            assert (await second(client,shared_id,b))["policy"]["weekday"]==40
    print("PASS household isolation, shared child updates, separate decisions and per-phone revocation")


if __name__=="__main__":
    asyncio.run(exercise())
