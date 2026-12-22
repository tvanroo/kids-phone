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


async def migrated_siblings(db, hosts, step):
    from custom_components.kids_phone.policy import Household, initial
    from custom_components.kids_phone.studio import change
    from custom_components.kids_phone.portable import export_family

    siblings={5586:"First",5588:"Second"}
    h=Household(initial("owner"))
    for name in siblings.values():
        h.admin("owner","child",dict(name=name,profile="Young Kids"))
    h.admin("owner","directory",dict(action="save",child="First",name="Example",family=True,
            number="+1"+"2025550186",groups=["Parents"],expectedRevision=h.state["revision"]))
    for name in siblings.values():
        change(h.state,dict(op="assign",child=name,rows={"everyday":{"contacts":"2","messages":"1"}}))
    state,cookie=dispatch(db,"",dict(op="register",name="fresh",phrase=secrets.token_urlsafe(24)),int(time.time()))
    def command(op,**fields):
        nonlocal state
        state=dispatch(db,cookie,dict(op=op,period=state["plan"]["id"],revision=state["revision"],
                                      **fields),int(time.time()),hosts)[0]
    phrase=secrets.token_urlsafe(24)
    command("import",archive=export_family(h.state,phrase),archivePhrase=phrase)
    assert not state["phones"]
    devices=set()
    for port,child in siblings.items():
        command("pair",child=child)
        await step(port,"pair",png=state["action"]["qr"].split(",",1)[1])
        confirmation=await adb(port,"exec-out","run-as","org.kidsphone.agent","cat","files/fixture-confirm")
        command("read")
        device,=set(state["phones"])-devices
        command("confirm",device=device,confirmation=confirmation.decode())
        assert state["action"]["ok"]
        devices.add(device)
        await step(port,"sync",expected=60)
        await step(port,"hostedGroup",included=child=="First")
    print("PASS migrated parent-only texting with distinct sibling visibility and SMS grants")
    command("read")
    for child,groups in (("First",[]),("Second",["Parents"])):
        command("groups",child=child,id=state["contacts"][0]["id"],groups=groups)
    for port,child in siblings.items():
        await step(port,"hostedGroup",included=child=="Second")
    command("read")
    assert set(state["phones"])==devices
    print("PASS swapped sibling access on both emulators without re-enrollment")


async def run(db, server, ca, cold_apks=()):
    hosts = ["https://127.0.0.1:18463","https://127.0.0.1:18464"]
    server.authorities = {url.split("://")[1] for url in hosts}
    test_run = secrets.token_hex(8)
    accounts = []
    reconnect=bool(cold_apks) or os.getenv("KIDS_PHONE_RECONNECT_TEST")=="1"
    if reconnect and any(os.getenv(name)=="1" for name in
                         ("KIDS_PHONE_MIGRATION_TEST","KIDS_PHONE_NETWORK_TEST","KIDS_PHONE_OFFLINE_TEST")):
        raise ValueError("Use fresh ordinary emulators for the reconnect test")
    async def step(port, op, **kwargs):
        payload = json.dumps(dict(run=test_run,reconnect=reconnect,ca=ca.cert_pem.bytes().decode(),**kwargs)).encode()
        await adb(port,"exec-in","run-as org.kidsphone.agent sh -c 'umask 077; mkdir -p files && cat > files/pair-test'",data=payload)
        result = await adb(port,"shell","am","instrument","-w","-e","class","org.kidsphone.agent.PairingTest",
                           "-e","pairStep",op,"org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
        if b"OK (1 test)" not in result:
            import re
            lines = re.findall(rb"PairingTest.kt:[0-9]+",result)
            raise RuntimeError(f"Hosted Android step {op} failed {lines[:2]}")

    migration=os.getenv("KIDS_PHONE_MIGRATION_TEST")=="1"
    if migration and os.getenv("KIDS_PHONE_NETWORK_TEST")=="1":
        raise ValueError("Use separate disposable emulators for migration and network tests")
    forwarded = []
    try:
        for port in (5586,5588):
            assert (await adb(port,"emu","avd","name")).splitlines()[0] == b"KidsPair"
            assert (await adb(port,"shell","getprop","sys.boot_completed")).strip() == b"1"
            network_test=port==5586 and os.getenv("KIDS_PHONE_NETWORK_TEST")=="1"
            if migration or reconnect:
                assert (await adb(port,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
                assert (await adb(port,"shell","dpm","list-owners")).strip()==b"no owners"
            if reconnect:
                accounts_on_device=await adb(port,"shell","dumpsys","account")
                assert [v.strip() for v in accounts_on_device.splitlines() if v.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
                assert (await adb(port,"shell","cmd","connectivity","airplane-mode")).strip()==b"disabled"
                if cold_apks:
                    if not __debug__ or (await adb(port,"shell","pm","list","packages","org.kidsphone.agent")).strip():
                        raise RuntimeError("Cold test requires fresh disposable AVDs and enabled checks")
                    for apk in cold_apks:
                        assert b"Success" in await adb(port,"install",str(apk))
            if network_test:
                assert (await adb(port,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
                accounts_on_device=await adb(port,"shell","dumpsys","account")
                assert [v.strip() for v in accounts_on_device.splitlines() if v.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
                assert b"org.kidsphone.agent/.Admin" in await adb(port,"shell","dpm","list-owners")
            for local in ("tcp:18463","tcp:18464"):
                await adb(port,"reverse","--no-rebind",local,f"tcp:{server.server_port}")
                forwarded.append((port,local))
            if migration:
                continue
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
            if reconnect:
                # Stop both radios before editing. The test process only observes
                # preferences. The production network callback does the exchange.
                async def airplane(value):
                    await adb(port,"shell","cmd","connectivity","airplane-mode",value)
                unavailable=asyncio.Event()
                def refuse(reader,writer):
                    writer.close()
                    unavailable.set()
                sink=None
                probe=None
                try:
                    await airplane("enable")
                    for _ in range(40):
                        if b"Active default network: none" in await adb(port,"shell","dumpsys","connectivity"):
                            break
                        await asyncio.sleep(0.5)
                    else:
                        raise AssertionError("Emulator retained a default network")
                    if port==5588:
                        # Neither endpoint is ready when the radios come back.
                        # Observe a failed connection before restoring only the secondary.
                        for route in ("tcp:18463","tcp:18464"):
                            await adb(port,"reverse","--remove",route)
                            forwarded.remove((port,route))
                        sink=await asyncio.start_server(refuse,"127.0.0.1",0)
                        await adb(port,"reverse","--no-rebind","tcp:18464",f"tcp:{sink.sockets[0].getsockname()[1]}")
                        forwarded.append((port,"tcp:18464"))
                    result=command("assign",child="Demo",rows={"everyday":{"messages":"2"}})
                    assert result["phones"][device]["status"].startswith("Settings pending")
                    cold=bool(cold_apks) and port==5586
                    if cold:
                        await step(port,"coldOffline",revision=result["revision"])
                        await adb(port,"shell","am","kill","org.kidsphone.agent")
                        for _ in range(30):
                            if not (await adb(port,"shell","pidof org.kidsphone.agent || true")).strip():
                                break
                            await asyncio.sleep(0.3)
                        else:
                            raise AssertionError("Agent process still alive")
                        state=await adb(port,"shell","cmd","jobscheduler","get-job-state","org.kidsphone.agent","73")
                        assert b"waiting" in state
                    else:
                        probe=asyncio.create_task(step(port,"autoReconnect",revision=result["revision"]))
                        for _ in range(50):
                            if probe.done():
                                await probe
                            ready=await adb(port,"shell","run-as org.kidsphone.agent sh -c 'if test -f files/offline-ready;then echo ready;fi'")
                            if ready.strip()==b"ready":
                                break
                            await asyncio.sleep(0.3)
                        else:
                            raise AssertionError("Agent did not verify its offline state")
                    if cold and os.getenv("KIDS_PHONE_IDLE_TEST")=="1":
                        try:
                            await adb(port,"shell","dumpsys","battery","unplug")
                            await adb(port,"shell","input","keyevent","KEYCODE_SLEEP")
                            await adb(port,"shell","cmd","deviceidle","force-idle")
                            assert (await adb(port,"shell","cmd","deviceidle","get","deep")).strip()==b"IDLE"
                            await airplane("disable")
                            for _ in range(40):
                                if b"Active default network: none" not in await adb(port,"shell","dumpsys","connectivity"):
                                    break
                                await asyncio.sleep(0.5)
                            else:
                                raise AssertionError("No network restored during idle")
                            assert (await adb(port,"shell","cmd","deviceidle","get","deep")).strip()==b"IDLE"
                            print("PASS network returned during forced idle")
                        finally:
                            await adb(port,"shell","cmd","deviceidle","unforce")
                            await adb(port,"shell","dumpsys","battery","reset")
                            await adb(port,"shell","input","keyevent","KEYCODE_WAKEUP")
                    else:
                        await airplane("disable")
                    if sink:
                        await asyncio.wait_for(unavailable.wait(),20)
                        assert command("read")["phones"][device]["status"].startswith("Settings pending")
                        await adb(port,"reverse","--remove","tcp:18464")
                        forwarded.remove((port,"tcp:18464"))
                        await adb(port,"reverse","--no-rebind","tcp:18464",f"tcp:{server.server_port}")
                        forwarded.append((port,"tcp:18464"))
                    if not cold:
                        await probe
                finally:
                    if sink:
                        sink.close()
                        await sink.wait_closed()
                    if (await adb(port,"shell","cmd","connectivity","airplane-mode")).strip()!=b"disabled":
                        await airplane("disable")
                for _ in range(240 if cold else 30):
                    report=command("read")["phones"][device]
                    if ("Ordinary install" in report["status"]
                            and report.get("studioStatus",{}).get("revision")==result["revision"]):
                        break
                    await asyncio.sleep(0.5)
                else:
                    raise AssertionError("No automatic revision receipt")
                if cold:
                    # The server records receipt before Android finishes the job.
                    # Starting instrumentation too early kills the worker process.
                    drained=0
                    for _ in range(90):
                        state=await adb(port,"shell","cmd jobscheduler get-job-state org.kidsphone.agent 73 2>&1 || true")
                        drained=drained+1 if b"Could not find job 73" in state else 0
                        if drained>=5:
                            break
                        await asyncio.sleep(0.5)
                    else:
                        raise AssertionError("Recovery job did not drain")
                    await step(port,"coldReceipt",revision=result["revision"])
                    state=await adb(port,"shell","cmd jobscheduler get-job-state org.kidsphone.agent 73 2>&1 || true")
                    assert b"Could not find job 73" in state
                    print("PASS OS-initiated recovery after Agent process exit")
                print("PASS automatic reconnect, Messages Off and dashboard receipt",port)
                accounts.append(device)
                continue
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
            if os.getenv("KIDS_PHONE_OFFLINE_TEST")=="1":
                await step(port,"historySave")
                routes=[local for target,local in forwarded if target==port]
                assert len(routes)==2
                for local in routes:
                    await adb(port,"reverse","--remove",local)
                    forwarded.remove((port,local))
                # Both phones miss two revisions. Only one loses read access.
                interrupted=port==5586
                for mode in ("2" if interrupted else "0","1"):
                    result=command("assign",child="Demo",rows={"everyday":{"contacts":policy,"messages":mode}})
                    await step(port,"historyOffline")
                # Reconnect through the secondary address alone.
                await adb(port,"reverse","--no-rebind",routes[1],f"tcp:{server.server_port}")
                forwarded.append((port,routes[1]))
                await step(port,"historyResume",revision=result["revision"],interrupted=interrupted)
                print("PASS offline cache and secondary reconnect with",
                      "fresh history" if interrupted else "continuous history")
            accounts.append(device)
        if migration:
            return await migrated_siblings(db,hosts,step)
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
        cold_apks=()
        if gradle:=os.getenv("KIDS_PHONE_COLD_GRADLE"):
            from cold_agent import fixture_build
            cold_apks=fixture_build(folder,gradle,ca)
        with serve(db,tls=tls) as server:
            Thread(target=server.serve_forever,daemon=True).start()
            try:
                asyncio.run(run(db,server,ca,cold_apks))
            finally:
                server.shutdown()
