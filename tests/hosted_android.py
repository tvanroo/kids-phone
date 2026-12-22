"""Exercise the standalone TLS service on two preinstalled disposable KidsPair AVDs."""
import asyncio
import json
import os
import secrets
import ssl
import time
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread

import trustme

from hosted.identity import dispatch
from hosted.preview import serve
from test_pairing import adb


async def run(db, server, ca):
    hosts = ["https://127.0.0.1:18463","https://127.0.0.1:18464"]
    server.authorities = {url.split("://")[1] for url in hosts}
    test_run = secrets.token_hex(8)
    accounts = []
    async def step(port, op, **kwargs):
        payload = json.dumps(dict(run=test_run,ca=ca.cert_pem.bytes().decode(),**kwargs)).encode()
        await adb(port,"exec-in","run-as org.kidsphone.agent sh -c 'umask 077; mkdir -p files && cat > files/pair-test'",data=payload)
        result = await adb(port,"shell","am","instrument","-w","-e","class","org.kidsphone.agent.PairingTest",
                           "-e","pairStep",op,"org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
        if b"OK (1 test)" not in result:
            import re
            lines = re.findall(rb"PairingTest.kt:[0-9]+",result)
            raise RuntimeError(f"Hosted Android step {op} failed {lines[:2]}")

    forwarded = []
    try:
        for port in (5586,5588):
            assert (await adb(port,"emu","avd","name")).splitlines()[0] == b"KidsPair"
            assert (await adb(port,"shell","getprop","sys.boot_completed")).strip() == b"1"
            network_test=port==5586 and os.getenv("KIDS_PHONE_NETWORK_TEST")=="1"
            if network_test:
                assert (await adb(port,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
                accounts_on_device=await adb(port,"shell","dumpsys","account")
                assert [v.strip() for v in accounts_on_device.splitlines() if v.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
                assert b"org.kidsphone.agent/.Admin" in await adb(port,"shell","dpm","list-owners")
            for local in ("tcp:18463","tcp:18464"):
                await adb(port,"reverse","--no-rebind",local,f"tcp:{server.server_port}")
                forwarded.append((port,local))
            result, cookie = dispatch(db,"",dict(op="register",name="demo"+str(port),
                                      phrase=secrets.token_urlsafe(24)),int(time.time()))
            def command(op, **fields):
                return dispatch(db,cookie,dict(op=op,period=result["plan"]["id"],revision=result["revision"],
                                              **fields),int(time.time()),hosts)[0]
            result = command("child",name="Demo",profile="Young Kids")
            result = command("contact",child="Demo",name="Sample",family=True,number="+1"+"20255501"+str(port)[-2:])
            result = command("pair",child="Demo")
            await step(port,"pair",png=result["action"]["qr"].split(",",1)[1])
            confirmation = await adb(port,"exec-out","run-as","org.kidsphone.agent","cat","files/fixture-confirm")
            result = command("read")
            device, = result["phones"]
            result = command("confirm",device=device,confirmation=confirmation.decode())
            assert result["action"]["ok"]
            await step(port,"sync",expected=60)
            await step(port,"sync",expected=60)
            result = command("read")
            if network_test:
                assert result["phones"][device]["network"]=="setup"
                result=command("network",child="Demo",dns="security.cloudflare-dns.com",vpn="")
                assert result["phones"][device]["network"]=="pending"
                await step(port,"sync",expected=60)
                try:
                    await step(port,"hostedDns")
                    assert command("read")["phones"][device]["network"]=="matched"
                    result=command("network",child="Demo",inherit=True)
                    await step(port,"sync",expected=60)
                    await step(port,"sync",expected=60)
                    assert command("read")["phones"][device]["network"]=="review"
                finally:
                    await step(port,"restoreDns")
                assert command("read")["phones"][device]["network"]=="setup"
                print("PASS hosted DNS delivery, Android settings, conflict report and recovery")
            else:
                assert "Ordinary install" in result["phones"][device]["status"]
                assert result["phones"][device]["network"]=="ordinary"
            result=command("addGroup",name="Team")
            result=command("policy",kind="contacts",item=dict(name="Practice",value=["Team"]))
            policy,=[key for key,item in result["studio"]["policies"]["contacts"].items()
                     if item["name"]=="Practice"]
            result=command("assign",child="Demo",rows={"everyday":{"contacts":policy,"messages":"1"}})
            for groups in (["Team","Friends"],["Friends"],["Team"]):
                result=command("groups",child="Demo",id=result["contacts"][0]["id"],groups=groups)
                await step(port,"hostedGroup",included="Team" in groups)
                result=command("read")
                assert set(result["phones"])=={device}
            print("PASS custom contact group grant, removal and reapproval with receive-only messaging")
            accounts.append(device)
        assert len(set(accounts)) == 2
        print("PASS two hosted household QR enrollments, confirmations and policy reports over TLS")
    finally:
        for port,local in forwarded:
            await adb(port,"reverse","--remove",local)


if __name__ == "__main__":
    ca = trustme.CA()
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ca.issue_cert("127.0.0.1").configure_cert(tls)
    with TemporaryDirectory() as folder:
        db = Path(folder)/"demo.sqlite"
        with serve(db,tls=tls) as server:
            Thread(target=server.serve_forever,daemon=True).start()
            try:
                asyncio.run(run(db,server,ca))
            finally:
                server.shutdown()
