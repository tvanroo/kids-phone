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


async def issue_ticket(admin, origin, *, as_guest=False):
    # Capture the real QR payload for this household in memory only.
    payload=[]
    make=segno.make
    def capture(raw,**kwargs):
        payload.append(json.loads(raw)["ticket"])
        return make(raw,**kwargs)
    with patch.object(segno,"make",capture):
        await admin("pair",child="Demo",hosts=[origin],as_guest=as_guest)
    ticket,=payload
    return ticket


async def zone_permissions(hass, admin, helper, origin):
    """A full Kids Phone delegation cannot substitute for native entity access."""
    from homeassistant.auth.const import GROUP_ID_READ_ONLY
    from homeassistant.auth.permissions.const import POLICY_READ

    zone="zone.synthetic_school"
    hass.states.async_set(zone,"0",dict(latitude=0,longitude=0,radius=90))
    assert not helper.groups and not helper.permissions.check_entity(zone,POLICY_READ)
    rights=(await admin("read"))["rights"]
    assert (await admin("permissions",user=helper.id,rights=rights))["ok"]
    assert set((await admin("read",as_guest=True))["rights"])==set(rights)

    profile="Young Kids"
    settings={"school":{"zone":zone},"zones":[zone]}
    for op in ("preview","profile"):
        await admin(op,denied=True,name=profile,settings=settings)
    await admin("child",denied=True,name="Demo",profile=profile,overrides=settings)
    ticket=await issue_ticket(admin,origin,as_guest=True)
    assert (await admin("profile",name=profile,settings=settings))["ok"]
    owner=await admin("read")
    assert zone in owner["availableZones"]
    assert owner["profiles"][profile]["school"]["zone"]==zone
    # Keep the original WebSocket open across both native group updates.
    before=await admin("access",as_guest=True)
    assert set(before)=={"accessStamp"}
    await hass.auth.async_update_user(helper,group_ids=[GROUP_ID_READ_ONLY])
    allowed=await admin("read",as_guest=True)
    assert allowed["profiles"][profile]["school"]["zone"]==zone
    assert before["accessStamp"]!=allowed["accessStamp"]
    assert await admin("access",as_guest=True)=={"accessStamp":allowed["accessStamp"]}
    await admin("pause_rule",as_guest=True,child="Demo",expectedId="",expectedUntil=0,
                expectedRevision=allowed["revision"],package="*",minutes=15)
    rule=(await admin("read"))["children"]["Demo"]["pauseRule"]["id"]
    await hass.auth.async_update_user(helper,group_ids=[])
    assert await admin("access",as_guest=True)==before
    guest=await admin("read",as_guest=True)
    assert zone not in json.dumps(guest) and rule not in json.dumps(guest)
    assert "pauseRule" not in guest["children"]["Demo"]
    from homeassistant.exceptions import HomeAssistantError
    try:
        await hass.services.async_call("kids_phone","pause_apps",{"rule":rule},blocking=True)
    except HomeAssistantError:
        pass
    else:
        raise AssertionError("An automation retained access after native permission loss")
    assert (await admin("read"))["children"]["Demo"]["pauseRule"]["stale"]
    await admin("preview",denied=True,name=profile,settings={})
    await admin("child",denied=True,name="Other",profile=profile)
    await admin("pair",denied=True,child="Demo",hosts=[origin])
    assert (await admin("read"))["revision"]==owner["revision"]
    return ticket


async def tracker_permissions(hass,admin,device):
    """Synthetic Companion entries in real HA registries, without a handset."""
    from homeassistant.helpers import device_registry, entity_registry

    entry,=hass.config_entries.async_entries("kids_phone")
    phone=device_registry.async_get(hass).async_get_or_create(
        config_entry_id=entry.entry_id,identifiers={("mobile_app","synthetic")})
    def register(domain):
        entity=entity_registry.async_get(hass).async_get_or_create(
            domain,"mobile_app","synthetic",device_id=phone.id,suggested_object_id="synthetic")
        hass.states.async_set(entity.entity_id,"private_value",{"latitude":0,"longitude":0})
        return entity.entity_id
    tracker=register("device_tracker")
    register("sensor")
    await admin("companion",denied=True,device=device,tracker=tracker)
    assert (await admin("companion",device=device,tracker=tracker))["ok"]
    owner=(await admin("read"))["devices"][device]
    assert owner["companion"]==tracker and "private_value" not in json.dumps(owner)
    assert owner["companionHealth"]["sensors"][0]["status"]=="recent"
    guest=await admin("read",as_guest=True)
    assert tracker not in json.dumps(guest) and not guest["trackers"]
    assert guest["devices"][device]["trackerRestricted"]
    assert not guest["devices"][device]["companionHealth"]["sensors"]
    await admin("companion",denied=True,device=device,tracker="")
    assert (await admin("read"))["devices"][device]["companion"]==tracker
    assert (await admin("companion",device=device,tracker=""))["ok"]
    return True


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
                if op=="zone_permissions":
                    pipe.send(await zone_permissions(hass,admin,helper,origin))
                elif op=="tracker_permissions":
                    pipe.send(await tracker_permissions(hass,admin,args["device"]))
                elif op=="trigger_reward":
                    from homeassistant.exceptions import HomeAssistantError
                    try:
                        await hass.services.async_call("kids_phone","grant_reward",args,blocking=True)
                    except HomeAssistantError:
                        pipe.send(False)
                    else:
                        pipe.send(True)
                elif op=="withdraw_location":
                    from homeassistant.auth.const import GROUP_ID_READ_ONLY
                    await hass.auth.async_update_user(helper,group_ids=[GROUP_ID_READ_ONLY])
                    rights=(await admin("read"))["rights"]
                    await admin("permissions",user=helper.id,rights=rights)
                    await admin("reward_arm",as_guest=True,**args)
                    rule=(await admin("read"))["children"]["Demo"]["rewardRule"]["id"]
                    await admin("permissions",user=helper.id,rights=[r for r in rights if r!="location"])
                    await admin("permissions",user=helper.id,rights=rights)
                    assert not (await admin("read"))["children"]["Demo"]["rewardRule"]["id"]
                    await hass.auth.async_update_user(helper,group_ids=[])
                    pipe.send(rule)
                elif op=="delegate":
                    pipe.send(await admin("permissions",user=helper.id,rights=["manage","unlock"]))
                elif op=="deactivate":
                    await hass.auth.async_deactivate_user(helper)
                    pipe.send(not helper.is_active)
                elif op=="pair":
                    pipe.send(await issue_ticket(admin,origin))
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
            async def enroll(admin,phone,other,device,key,*,restricted=False):
                ticket={"ticket":admin("pair")}
                await other(client,device,key,ticket,403)
                pending=await phone(client,device,key,ticket)
                assert pending["pending"] and "policy" not in pending
                args=dict(device=device,confirmation=pending["confirmation"])
                if restricted:
                    # Neither a correct code nor repeated guesses confer native access.
                    admin("confirm",denied=True,**args)
                    for _ in range(3):
                        admin("confirm",denied=True,device=device,confirmation="wrong",reportAttempts=True)
                    wrong=admin("confirm",device=device,confirmation="wrong",reportAttempts=True)
                    assert wrong=={"ok":False,"remaining":2}
                assert admin("confirm",**args)["ok"]
                if restricted:
                    reply=await phone(client,device,key)
                    assert reply["boundary"]==dict(id="zone.synthetic_school",latitude=0,longitude=0,radius=90)
                    print("PASS native zone permissions, enrollment and authorized boundary delivery")

            shared_id,extra_id=secrets.token_hex(16),secrets.token_hex(16)
            a,b,extra=(secrets.token_hex(32) for _ in range(3))
            await enroll(left,first,second,shared_id,a)
            await enroll(left,first,second,extra_id,extra)
            # The guest could enroll before the owner assigned the zone. The QR is now stale.
            ticket=right("zone_permissions")
            await second(client,shared_id,b,{"ticket":ticket},403)
            assert not right("read")["devices"]
            await enroll(right,second,first,shared_id,b,restricted=True)
            assert right("tracker_permissions",device=shared_id)
            print("PASS native tracker access, sensor privacy and link protection")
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
            # A rule must stay with its phone and server even when device IDs overlap.
            revision=left("read")["revision"]
            other_revision=right("read")["revision"]
            report={"status":{"revision":revision,"timeReward":True}}
            other_report={"status":{"revision":other_revision,"timeReward":True}}
            await first(client,shared_id,a,report)
            await first(client,extra_id,extra,report)
            await second(client,shared_id,b,other_report)
            args=dict(child="Demo",device=shared_id,minutes=5,expectedId="")
            retired=right("withdraw_location",expectedRevision=other_revision,**args)
            assert not right("trigger_reward",rule=retired)
            left("reward_arm",expectedRevision=revision,**args)
            reward=left("read")["children"]["Demo"]["rewardRule"]["id"]
            assert not right("trigger_reward",rule=reward)
            assert left("trigger_reward",rule=reward)
            assert "timeReward" in await first(client,shared_id,a,report)
            assert "timeReward" not in await first(client,extra_id,extra,report)
            assert "timeReward" not in await second(client,shared_id,b,other_report)
            until=left("read")["children"]["Demo"]["rewardRule"]["until"]
            left("reward_cancel",child="Demo",expectedId=reward,until=until)
            print("PASS one reward across two phones, overlapping household IDs and location withdrawal")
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
