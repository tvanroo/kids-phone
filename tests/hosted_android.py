"""Exercise the standalone TLS service on two preinstalled disposable KidsPair AVDs."""
import asyncio
import hashlib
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
from test_pairing import adb, write_pair_fixture

ports = os.getenv("KIDS_PHONE_PAIR_PORTS", "5586,5588")
if ports not in ("5586,5588", "5590,5588", "5586,5590"):
    raise ValueError("Use two distinct dedicated KidsPair ports")
FIRST_PORT, SECOND_PORT = map(int, ports.split(","))


async def migrated_siblings(db, hosts, step):
    from custom_components.kids_phone.policy import Household, initial
    from custom_components.kids_phone.studio import change
    from custom_components.kids_phone.portable import export_family

    siblings={FIRST_PORT:"First",SECOND_PORT:"Second"}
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

    entry, = state["contacts"]
    details = dict(id=entry["id"], name="Coach", number=entry["number"], address="Test Road")
    command("editContact",scope="Second",**details)
    await step(FIRST_PORT,"hostedRemoved",number=entry["number"])
    await step(SECOND_PORT,"hostedGroup",included=True,expectedName="Coach",expectedAddress="Test Road")
    command("editContact",scope=None,**details)
    await step(FIRST_PORT,"hostedGroup",included=False)
    await step(SECOND_PORT,"hostedGroup",included=True,expectedName="Coach",expectedAddress="Test Road")
    command("removeContact",id=entry["id"])
    for port in siblings:
        await step(port,"hostedRemoved",number=entry["number"])
    command("read")
    assert not state["contacts"] and set(state["phones"]) == devices
    print("PASS narrowed, shared and removed an imported contact on both paired phones")


async def watch_launcher(port, agent, run, device, step, command, state, *, messages=False):
    """Observe real launcher reads and the HTTPS waiter without issuing another sync."""
    from unittest.mock import patch
    from hosted import preview
    original=preview.sync
    waits=[]
    reports=[]
    initial_revision=state["revision"]
    def observe(db, target, proof, body, now):
        if target==device and "contactWait" in body:
            waits.append(time.monotonic())
        elif target==device and body.get("status",{}).get("revision",0)>initial_revision:
            reports.append(body["status"]["revision"])
            if port==FIRST_PORT and len(reports)==1:
                # A second parent edit lands while the first receipt is in flight.
                command("country",country="GB")
            elif port==SECOND_PORT and len(reports)<=2:
                # Reject both routes before the server can record the receipt.
                raise ValueError
        return original(db,target,proof,body,now)

    async def marker(name):
        for _ in range(60):
            if task.done():
                await task
                raise AssertionError("Observer ended early")
            files=await adb(port,"exec-out","run-as",agent,"ls","files")
            if (name+"-"+run).encode() in files.split():
                return
            await asyncio.sleep(.25)
        raise AssertionError("Launcher observation timed out")

    async def receipt():
        for _ in range(80):
            if command("read")["phones"][device]["settingsReceipt"]=="current":
                return
            await asyncio.sleep(.25)
        raise AssertionError("No automatic dashboard receipt")

    entry,=state["contacts"]
    if messages:
        from scripts import check_sms_role as sms
        sms.SERIAL=f"emulator-{port}"
        holder=sms.sms_holder()
        assert holder and holder!=sms.LAUNCHER and entry["number"]=="+1"+"20255501"+str(port)[-2:]
        old, draft, hidden, fresh = [prefix+secrets.token_hex(3) for prefix in ("Prior","Draft","Hidden","New")]
    with patch.object(preview,"sync",observe):
        task=asyncio.create_task(step(port,"observeLauncher",number=entry["number"],reapprove=messages))
        try:
            await marker("watch")
            assert not waits
            if messages:
                sms.role(True)
                sms.adb("emu","sms","send",entry["number"],old)
                sms.open_messages()
                sms.screen("Back home","Text message",old,"Reply")
                if port==SECOND_PORT:
                    sms.type_draft(draft)
            else:
                await adb(port,"shell","am","start","-W","-n","org.kidsphone.launcher/.Home")
            for _ in range(45):
                if len(waits)>=3:
                    break
                await asyncio.sleep(.4)
            # More than one six-second lease, with bounded polling on a fast reply.
            assert len(waits)>=3 and waits[2]-waits[0]>=7.8
            changed=command("removeContact",id=entry["id"])
            assert changed["phones"][device]["settingsReceipt"]=="pending"
            await marker("withdrawn")
            await receipt()
            if port==FIRST_PORT:
                assert len(reports)>=2 and reports[1]>reports[0]
                print("PASS concurrent edit confirmed without another contact change")
            else:
                assert len(reports)>=3 and len(set(reports[:3]))==1
                print("PASS automatic receipt after both routes rejected confirmation")
            if messages:
                # Observe the actual automatic transition before launching or tapping anything.
                sms.screen("Messages","Contacts","Phone",forbidden=(old,draft,"Back home","Text message","Reply"))
                sms.silent_delivery(entry["number"],hidden)
                sms.tap_messages(sms.screen("Messages",forbidden=(old,draft,hidden)))
                sms.screen("Back home","Text message",forbidden=(old,draft,hidden,"Reply"))
                command("contact",child="Demo",family=True,name="Sample",number=entry["number"])
                await marker("readmitted")
                await receipt()
                print("PASS automatic dashboard receipts after withdrawal and reapproval")
                sms.tap_messages(sms.screen("Messages","Contacts",forbidden=(old,draft,hidden,"Back home")))
                sms.adb("emu","sms","send",entry["number"],fresh)
                sms.screen("Text message",fresh,"Reply",forbidden=(old,draft,hidden))
                print("PASS open Messages closed on withdrawal and only fresh delivery appeared after reapproval")
            await adb(port,"shell","input","keyevent","KEYCODE_HOME")
            await asyncio.sleep(8)
            stopped=len(waits)
            await asyncio.sleep(5)
            assert len(waits)==stopped
            print("PASS foreground contact removal, SMS grant withdrawal and idle listener shutdown")
        finally:
            try:
                if messages:
                    if sms.sms_holder()==sms.LAUNCHER:
                        sms.role(False)
                    assert sms.sms_holder()==holder
            finally:
                await adb(port,"shell","run-as",agent,"touch","files/done-"+run)
                await task


async def run(db, server, ca, cold_apks=()):
    hosts = ["https://127.0.0.1:18463","https://127.0.0.1:18464"]
    server.authorities = {url.split("://")[1] for url in hosts}
    test_run = secrets.token_hex(8)
    accounts = []
    period_mode=os.getenv("KIDS_PHONE_PERIOD_REPORT","")
    if period_mode not in ("","1","offline","weekly","exception","exception-screen"):
        raise ValueError("Choose 1, offline, weekly, exception or exception-screen for period reporting")
    period_report=bool(period_mode)
    if period_report and FIRST_PORT!=5586:
        raise ValueError("Period observations use emulator-5586")
    message_test=os.getenv("KIDS_PHONE_FOREGROUND_SMS_TEST")=="1"
    foreground_test=message_test or os.getenv("KIDS_PHONE_FOREGROUND_TEST")=="1"
    reconnect=bool(cold_apks) or os.getenv("KIDS_PHONE_RECONNECT_TEST")=="1"
    if foreground_test and (not __debug__ or reconnect):
        raise ValueError("Use fresh ordinary emulators for the foreground test")
    reconnect=reconnect or foreground_test
    if period_report and (not __debug__ or reconnect or any(os.getenv(name)=="1" for name in
            ("KIDS_PHONE_MIGRATION_TEST","KIDS_PHONE_NETWORK_TEST","KIDS_PHONE_OFFLINE_TEST"))):
        raise ValueError("Use a fresh disposable owner emulator for period reports")
    if reconnect and any(os.getenv(name)=="1" for name in
                         ("KIDS_PHONE_MIGRATION_TEST","KIDS_PHONE_NETWORK_TEST","KIDS_PHONE_OFFLINE_TEST")):
        raise ValueError("Use fresh ordinary emulators for the reconnect test")
    sms_bundle=os.getenv("KIDS_PHONE_STAGE_SMS_BUNDLE")
    enrollment=os.getenv("KIDS_PHONE_STAGE_ENROLL_BUNDLE")
    process_test=os.getenv("KIDS_PHONE_STAGE_PROCESS_TEST")=="1"
    if process_test and not enrollment:
        raise ValueError("Process testing requires an ordinary staging enrollment bundle")
    if enrollment and (not __debug__ or reconnect or period_report or sms_bundle or
                       any(os.getenv(name)=="1" for name in ("KIDS_PHONE_MIGRATION_TEST",
                           "KIDS_PHONE_NETWORK_TEST","KIDS_PHONE_OFFLINE_TEST","KIDS_PHONE_UPGRADE_TEST"))):
        raise ValueError("Use two fresh ordinary staging emulators for enrollment")
    namespace="org.kidsphone.stage" if sms_bundle or enrollment else "org.kidsphone"
    if enrollment:
        from scripts import package_preview as pkg
        version,archive=pkg.integration(pkg.ROOT)
        pkg.verify(Path(enrollment),version,archive,"stage")
        names=pkg.filenames(version,"stage")
    agent=namespace+".agent"
    if sms_bundle:
        from scripts import package_preview as pkg
        from scripts import check_sms_role as probe
        version,archive=pkg.integration(pkg.ROOT)
        pkg.verify(Path(sms_bundle),version,archive,"stage-sms")
        names=pkg.filenames(version,"stage-sms")
        baseline_dir=Path(os.environ["KIDS_PHONE_STAGE_BASE_BUNDLE"])
        pkg.verify(baseline_dir,version,archive,"stage")
        baseline_names=pkg.filenames(version,"stage")
    upgrade=bool(sms_bundle) or os.getenv("KIDS_PHONE_UPGRADE_TEST")=="1"
    if upgrade and (not __debug__ or reconnect or period_report or any(os.getenv(name)=="1" for name in
            ("KIDS_PHONE_MIGRATION_TEST","KIDS_PHONE_NETWORK_TEST","KIDS_PHONE_OFFLINE_TEST"))):
        raise ValueError("Use two fresh ordinary emulators for the upgrade test")
    async def step(port, op, **kwargs):
        payload = json.dumps(dict(run=test_run,reconnect=reconnect or upgrade,upgrade=upgrade,periodReport=period_report,ca=ca.cert_pem.bytes().decode(),**kwargs)).encode()
        await write_pair_fixture(port, agent, payload)
        result = await adb(port,"shell","am","instrument","-w","-e","class",agent+".PairingTest",
                           "-e","pairStep",op,agent+".test/androidx.test.runner.AndroidJUnitRunner")
        if op=="autoPair" and kwargs.get("stopEnrollment"):
            assert b"Process crashed" in result and b"OK (1 test)" not in result
            assert not (await adb(port,"shell",f"pidof {agent} || true")).strip()
            return
        if b"OK (1 test)" not in result:
            import re
            lines = re.findall(rb"(?:PairingTest|ManagedPinTest).kt:[0-9]+",result)
            raise RuntimeError(f"Hosted Android step {op} failed {lines[:2]}")

    async def verify_installed(port,module,apk):
        installed=await adb(port,"shell","pm","path",namespace+"."+module)
        path=installed.decode().strip().removeprefix("package:")
        assert path.startswith("/data/app/") and path.endswith("/base.apk")
        digest=await adb(port,"shell","sha256sum",path)
        assert digest.split()[0].decode()==hashlib.sha256(apk.read_bytes()).hexdigest()

    migration=os.getenv("KIDS_PHONE_MIGRATION_TEST")=="1"
    if migration and os.getenv("KIDS_PHONE_NETWORK_TEST")=="1":
        raise ValueError("Use separate disposable emulators for migration and network tests")
    restore_phone=False
    forwarded = []
    restore_radios=False
    try:
        for port in (FIRST_PORT,SECOND_PORT):
            assert (await adb(port,"emu","avd","name")).splitlines()[0] == b"KidsPair"
            assert (await adb(port,"shell","getprop","sys.boot_completed")).strip() == b"1"
            network_test=port==FIRST_PORT and os.getenv("KIDS_PHONE_NETWORK_TEST")=="1"
            if migration or reconnect or upgrade or enrollment:
                assert (await adb(port,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
                assert (await adb(port,"shell","dpm","list-owners")).strip()==b"no owners"
            if upgrade:
                for module in ("agent","launcher"):
                    installed=await adb(port,"shell","pm","path",namespace+"."+module)
                    assert installed.startswith(b"package:"), "Install both baseline debug APKs first"
                    if sms_bundle:
                        await verify_installed(port,module,baseline_dir/baseline_names[module])
            if enrollment:
                for module in ("agent","launcher"):
                    await verify_installed(port,module,Path(enrollment)/names[module])
            if reconnect or upgrade or enrollment:
                accounts_on_device=await adb(port,"shell","dumpsys","account")
                assert [v.strip() for v in accounts_on_device.splitlines() if v.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
                assert (await adb(port,"shell","cmd","connectivity","airplane-mode")).strip()==b"disabled"
                if cold_apks:
                    if not __debug__ or (await adb(port,"shell","pm","list","packages","org.kidsphone.agent")).strip():
                        raise RuntimeError("Cold test requires fresh disposable AVDs and enabled checks")
                    for apk in cold_apks:
                        assert b"Success" in await adb(port,"install",str(apk))
            if network_test or period_report:
                assert (await adb(port,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
                accounts_on_device=await adb(port,"shell","dumpsys","account")
                assert [v.strip() for v in accounts_on_device.splitlines() if v.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
                assert b"org.kidsphone.agent/.Admin" in await adb(port,"shell","dpm","list-owners")
            for local in ("tcp:18463","tcp:18464"):
                await adb(port,"reverse","--no-rebind",local,f"tcp:{server.server_port}")
                forwarded.append((port,local))
            if migration:
                continue
            phrase=secrets.token_urlsafe(24)
            result, cookie = dispatch(db,"",dict(op="register",name="demo"+str(port),
                                      phrase=phrase),int(time.time()))
            def command(op, **fields):
                nonlocal result
                result=dispatch(db,cookie,dict(op=op,period=result["plan"]["id"],revision=result["revision"],
                                               **fields),int(time.time()),hosts)[0]
                return result
            result = command("child",name="Demo",profile="Young Kids")
            result = command("contact",child="Demo",name="Sample",family=True,number="+1"+"20255501"+str(port)[-2:])
            result = command("pair",child="Demo")
            if enrollment:
                # One uninterrupted setup and one approval while setup is closed.
                reopen=port==SECOND_PORT and not process_test
                expire=process_test and port==SECOND_PORT
                approved=asyncio.Event()
                async def approve_screen():
                    for _ in range(100):
                        code=await adb(port,"shell",f"run-as {agent} sh -c 'if test -f files/fixture-confirm; then cat files/fixture-confirm; fi'")
                        if len(code)==8 and code.isdigit():
                            break
                        await asyncio.sleep(0.25)
                    else:
                        raise RuntimeError("No numeric confirmation displayed")
                    device,=command("read")["phones"]
                    assert result["phones"][device]["status"]=="Awaiting code"
                    if reopen:
                        for route in ("tcp:18463","tcp:18464"):
                            await adb(port,"reverse","--remove",route)
                            forwarded.remove((port,route))
                    assert command("confirm",device=device,confirmation=code.decode())["action"]["ok"]
                    if process_test:
                        if expire:
                            # Let Android's elapsed clock consume the original one-minute session.
                            await asyncio.sleep(61)
                        assert not (await adb(port,"shell",f"pidof {agent} || true")).strip()
                        assert command("read")["phones"][device]["settingsReceipt"]!="current"
                        approved.set()
                    if reopen:
                        await adb(port,"shell","run-as",agent,"touch","files/approved-"+test_run)
                        for _ in range(50):
                            ready=await adb(port,"shell",f"run-as {agent} sh -c 'if test -f files/retry-{test_run}; then echo ready; fi'")
                            if ready.strip()==b"ready":
                                break
                            await asyncio.sleep(0.25)
                        else:
                            raise RuntimeError("Reopened setup did not show the offline retry")
                        assert command("read")["phones"][device]["settingsReceipt"]!="current"
                        await adb(port,"reverse","--no-rebind","tcp:18464",f"tcp:{server.server_port}")
                        forwarded.append((port,"tcp:18464"))
                    for _ in range(40):
                        phone=command("read")["phones"][device]
                        if phone.get("settingsReceipt")=="current":
                            assert phone["confirmed"] and phone["status"]=="Parent mode"
                            await adb(port,"shell","run-as",agent,"touch","files/receipt-"+test_run)
                            return device
                        await asyncio.sleep(0.5)
                    raise RuntimeError("Hosted enrollment did not automatically acknowledge settings")
                png=result["action"]["qr"].split(",",1)[1]
                if process_test:
                    await step(port,"autoPair",hostedEnrollment=True,stopEnrollment=True,
                               expireEnrollment=expire,png=png)
                    async def restart():
                        await approved.wait()
                        await step(port,"resumeEnrollment",expireEnrollment=expire)
                    _,device=await asyncio.gather(restart(),approve_screen())
                    assert list(command("read")["phones"])==[device]
                    print("PASS process restart with", "expired session and original password" if expire else "original parent deadline")
                else:
                    _,device=await asyncio.gather(
                        step(port,"autoPair",hostedEnrollment=True,reopenEnrollment=reopen,png=png),
                        approve_screen())
                accounts.append(device)
                print("PASS displayed code, automatic enrollment and current settings receipt")
                if reopen:
                    print("PASS reopened setup while offline, hidden digits and recovery via secondary route")
                continue
            await step(port,"pair",png=result["action"]["qr"].split(",",1)[1])
            confirmation = await adb(port,"exec-out","run-as",agent,"cat","files/fixture-confirm")
            result = command("read")
            device, = result["phones"]
            result = command("confirm",device=device,confirmation=confirmation.decode())
            assert result["action"]["ok"]
            if period_report:
                from datetime import datetime, timedelta
                from scripts.check_alarm_recovery import foreground, APP, HOME
                offline=period_mode=="offline"
                assert b"android.permission.READ_PHONE_STATE: granted=false" in await adb(
                    port,"shell","dumpsys","package","org.kidsphone.agent")
                result=command("rules",child="Demo",changes=dict(weekdayStart="00:00",weekendStart="00:00",end="23:59"))
                assert (await adb(port,"shell","cmd","connectivity","airplane-mode")).strip()==b"disabled"
                pkg="org.example.kidsfixture"
                result=command("policy",kind="required",item=dict(name="Reader",value=[pkg]))
                reader,=[key for key,v in result["studio"]["policies"]["required"].items() if v["name"]=="Reader"]
                # Leave enough time to activate the kiosk and observe Everyday.
                while True:
                    clock=(await adb(port,"shell","date","+%H:%M:%S")).decode().strip()
                    current=datetime.strptime(clock,"%H:%M:%S")
                    if current.second<=30:
                        break
                    await asyncio.sleep(61-current.second)
                exception=period_mode in ("exception","exception-screen")
                weekly=exception or period_mode=="weekly"
                if weekly:
                    if exception:
                        command("rules",child="Demo",changes=dict(requests=dict(schedule=dict(enabled=True,minutes=5))))
                    result=command("assign",child="Demo",rows={"everyday":{"required":reader}})
                    result=command("rules",child="Demo",changes=dict(breaks=[dict(days=list(range(1,8)),
                        start=(current+timedelta(minutes=1)).strftime("%H:%M"),
                        end=(current+timedelta(minutes=4)).strftime("%H:%M"))]))
                else:
                    result=command("period",item=dict(name="School",days=list(range(1,8)),priority=10,
                        start=(current+timedelta(minutes=1)).strftime("%H:%M"),
                        end=(current+timedelta(minutes=4)).strftime("%H:%M")))
                    school,=result["studio"]["periods"]
                    result=command("assign",child="Demo",rows={"everyday":{"required":reader},school:{"required":"0"}})
                probe=asyncio.create_task(step(port,"periodReport",revision=result["revision"],weekly=weekly,exception=exception,
                                                   requestScreen=period_mode=="exception-screen"))
                baseline=False
                restored=False
                while not probe.done():
                    phone=command("read")["phones"][device]
                    status=phone.get("studioStatus",{})
                    if status.get("revision")==result["revision"]:
                        check=status.get("checks",{}).get(pkg)
                        if status["period"]=="Everyday" and check=="removalBlocked":
                            if not baseline:
                                await asyncio.to_thread(foreground,APP,10,True)
                                assert phone["dialerReady"] is True and phone["phoneStateAccess"] is False
                            if weekly:
                                assert phone["scheduleBreaks"] is True
                                baseline=True
                                while not probe.done():
                                    if b"suspended=true" in await adb(port,"shell","dumpsys","package",pkg):
                                        await asyncio.to_thread(foreground,HOME,8)
                                        await adb(port,"shell","run-as","org.kidsphone.agent","touch","files/period-received")
                                        if exception:
                                            for _ in range(76):
                                                requests=command("read")["scheduleRequests"]
                                                if requests or probe.done():
                                                    break
                                                await asyncio.sleep(.25)
                                            if probe.done():
                                                await probe
                                            (rid,request),=requests.items()
                                            assert request["scope"]=="break:0" and request["device"]==device
                                            assert request["minutes"]==5 and request["state"]=="pending"
                                            command("scheduleDecision",request=rid,device=device,child="Demo",
                                                    scope=request["scope"],until=request["until"],approve=True,minutes=1)
                                        await probe
                                        if exception:
                                            print("PASS one-minute hosted exception delivered without manual sync",period_mode)
                                        print("PASS hosted weekly break suspended required app and returned to locked Home")
                                        return
                                    await asyncio.sleep(.5)
                                await probe
                                raise AssertionError("Weekly break missed")
                            if offline and not baseline:
                                for route in ("tcp:18463","tcp:18464"):
                                    await adb(port,"reverse","--remove",route)
                                    forwarded.remove((port,route))
                                restore_radios=True
                                await adb(port,"shell","cmd","connectivity","airplane-mode","enable")
                                for _ in range(40):
                                    if b"Active default network: none" in await adb(port,"shell","dumpsys","connectivity"):
                                        break
                                    await asyncio.sleep(0.25)
                                else:
                                    raise AssertionError("Default network still available")
                                before=await adb(port,"shell","dumpsys","package",pkg)
                                assert b"suspended=false" in before
                            if offline and not baseline:
                                # Restore access while disconnected.
                                restore_phone=True
                                await adb(port,"shell","pm","grant","org.kidsphone.agent",
                                          "android.permission.READ_PHONE_STATE")
                            baseline=True
                            if offline and not restored:
                                state=await adb(port,"shell","dumpsys","package",pkg)
                                if b"suspended=true" in state:
                                    await asyncio.to_thread(foreground,HOME,8)
                                    cached=command("read")["phones"][device]
                                    assert cached["studioStatus"]==status and cached["phoneStateAccess"] is False
                                    await adb(port,"reverse","--no-rebind","tcp:18464",f"tcp:{server.server_port}")
                                    forwarded.append((port,"tcp:18464"))
                                    await adb(port,"shell","cmd","connectivity","airplane-mode","disable")
                                    restore_radios=False
                                    restored=True
                        if status["period"]=="School" and check=="suspended":
                            await asyncio.to_thread(foreground,HOME,8)
                            assert phone["dialerReady"] is True and phone["phoneStateAccess"] is offline
                            if not offline:
                                # Let the scheduled receipt finish. Only a permission
                                # change on visible Home should trigger the next report.
                                await asyncio.sleep(2)
                                assert command("read")["phones"][device]["phoneStateAccess"] is False
                                restore_phone=True
                                await adb(port,"shell","pm","grant","org.kidsphone.agent",
                                          "android.permission.READ_PHONE_STATE")
                                for _ in range(32):
                                    latest=command("read")["phones"][device]
                                    if latest["phoneStateAccess"] is True:
                                        assert latest["studioStatus"]==status
                                        break
                                    await asyncio.sleep(.25)
                                else:
                                    raise AssertionError("No foreground Phone permission report")
                                print("PASS permission recovery while Home remains in School without manual sync")
                            await adb(port,"shell","run-as","org.kidsphone.agent","touch","files/period-received")
                            break
                    await asyncio.sleep(0.5)
                await probe
                assert baseline and status["apps"][pkg]=="paused" and (not offline or restored)
                if offline:
                    print("PASS restriction applied offline before report through secondary route")
                print("PASS hosted parent readback of missing and restored Phone permission over TLS")
                print("PASS locked foreground app withdrawal, Home return and dialer permission")
                print("PASS same-revision managed period switch, Android suspension and automatic service receipt")
                return
            await step(port,"sync",expected=60)
            await step(port,"sync",expected=60)
            result = command("read")
            if foreground_test:
                await watch_launcher(port,agent,test_run,device,step,command,result,messages=message_test)
                accounts.append(device)
                continue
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
                    if port==SECOND_PORT:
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
                    cold=bool(cold_apks) and port==FIRST_PORT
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
            await step(port,"request")
            result=command("read")
            (rid, pending),=result["unlocks"].items()
            assert pending["device"]==device
            result=command("parentAccess",request=rid,**dict(pending,approve=True,phrase=phrase,minutes=2))
            assert not result["unlocks"]
            if upgrade:
                await step(port,"upgradeStart")
                if sms_bundle:
                    probe.SERIAL=f"emulator-{port}"
                    probe.LAUNCHER=namespace+".launcher"
                    original_holder=probe.sms_holder()
                    assert original_holder and original_holder!=probe.LAUNCHER
                    probe.adb("shell","am","start","-W","-n",probe.LAUNCHER+"/.Home")
                    probe.screen("PARENT MODE","SMS is unavailable on this build or device.",
                                 forbidden=("Set home app","Messages"))
                order=("agent","launcher") if port==FIRST_PORT else ("launcher","agent")
                for module,stage in zip(order,("upgradeCheck","upgradeEnd")):
                    apk=Path(__file__).resolve().parents[1]/"android"/module/"build/outputs/apk/debug"/f"{module}-debug.apk"
                    if sms_bundle:
                        apk=Path(sms_bundle)/names[module]
                    assert b"Success" in await adb(port,"install","-r",str(apk))
                    await verify_installed(port,module,apk)
                    await step(port,stage,beforeAgent=module=="launcher" and stage=="upgradeCheck")
                print("PASS parent access closed on Agent replacement, pairing and recovery verifier retained", *order)
                await step(port,"request")
                (rid, pending),=command("read")["unlocks"].items()
                assert pending["device"]==device
                command("parentAccess",request=rid,**dict(pending,approve=True,phrase=phrase,minutes=2))
                await step(port,"approvalUi")
                print("PASS interrupted approval checks stay locked, fresh foreground check opens once")
            else:
                await step(port,"accept")
                print("PASS hosted parent approval, local exit and replay rejection")
            result=command("addGroup",name="Team")
            result=command("policy",kind="contacts",item=dict(name="Practice",value=["Team"]))
            policy,=[key for key,item in result["studio"]["policies"]["contacts"].items()
                     if item["name"]=="Practice"]
            result=command("assign",child="Demo",rows={"everyday":{"contacts":policy,"messages":"1"}})
            if sms_bundle:
                home_country="GB" if port==FIRST_PORT else "US"
                result=command("country",country=home_country)
                probe.role(True)
                sender="+1"+"20255501"+str(port)[-2:]
                hidden="Excluded"+secrets.token_hex(3)
            for groups in (["Team","Friends"],["Friends"],["Team"]):
                result=command("groups",child="Demo",id=result["contacts"][0]["id"],groups=groups)
                await step(port,"hostedGroup",included="Team" in groups)
                if sms_bundle and groups==["Friends"]:
                    # Report the just-applied revision before reading the dashboard.
                    await step(port,"hostedGroup",included=False,homeCountry=home_country)
                    result=command("read")
                    access=result["phones"][device]["smsAccess"]
                    assert access==dict(sms=True,smsRead=True,smsReceive=True,smsSend=True,smsLine=True)
                    probe.silent_delivery(sender,hidden)
                if sms_bundle and groups==["Team"]:
                    fresh="Fresh"+secrets.token_hex(3)
                    probe.adb("emu","sms","send",sender,fresh)
                    probe.open_messages()
                    probe.screen("KIDS PHONE","Read only",fresh,forbidden=(hidden,"Send","Text message"))
                    probe.role(False)
                    assert probe.sms_holder()==original_holder
                    print("PASS staging SMS role, excluded delivery and fresh-only read access")
                result=command("read")
                assert set(result["phones"])=={device}
            if not upgrade:
                await step(port,"hostedGroup",included=True)
                assert command("read")["phones"][device]["agentTexting"]=="receive"
            if not upgrade and os.getenv("KIDS_PHONE_OFFLINE_TEST")!="1":
                # Cover the full local day without relying on the host or phone time zone.
                # Only Messages changes. Contacts must fall back to Everyday.
                rows={"everyday":{"contacts":policy,"messages":"0"}}
                for name,start,end,priority in (("Morning","00:00","12:00",40),("Afternoon","12:00","00:00",41)):
                    result=command("period",item=dict(name=name,start=start,end=end,priority=priority,
                                                     days=list(range(1,8))))
                    key,=[k for k,v in result["studio"]["periods"].items() if v["name"]==name]
                    rows[key]={"messages":"1"}
                result=command("assign",child="Demo",rows=rows)
                for _ in range(2):
                    await step(port,"hostedGroup",included=True,scheduled=True)
                observed=command("read")["phones"][device]
                assert observed["agentTexting"]=="receive"
                assert observed["studioStatus"]["period"] in ("Morning","Afternoon")
                print("PASS scheduled receive-only mode reported over Everyday send and receive")
            print("PASS custom contact group grant, removal and reapproval with receive-only messaging")
            if sms_bundle:
                for module in reversed(order):
                    apk=baseline_dir/baseline_names[module]
                    assert b"Success" in await adb(port,"install","-r",str(apk))
                    await verify_installed(port,module,apk)
                await step(port,"upgradeEnd",beforeAgent=False)
                assert probe.sms_holder()==original_holder
                result=command("read")
                assert result["phones"][device]["smsAccess"]==dict(
                    sms=False,smsRead=False,smsReceive=False,smsSend=False,smsLine=None)
                print("PASS hosted SMS role, line and permission reports during use and after rollback")
                probe.adb("shell","am","start","-W","-n",probe.LAUNCHER+"/.Home")
                probe.screen("KIDS PHONE","Phone",forbidden=("Messages",fresh,hidden))
                print("PASS original staging pair, role holder, credentials and policy sync restored")
            if os.getenv("KIDS_PHONE_OFFLINE_TEST")=="1":
                await step(port,"historySave")
                routes=[local for target,local in forwarded if target==port]
                assert len(routes)==2
                for local in routes:
                    await adb(port,"reverse","--remove",local)
                    forwarded.remove((port,local))
                # Both phones miss two revisions. Only one loses read access.
                interrupted=port==FIRST_PORT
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
        if restore_radios:
            await adb(FIRST_PORT,"shell","cmd","connectivity","airplane-mode","disable")
        for port,local in forwarded:
            await adb(port,"reverse","--remove",local)
        if restore_phone:
            await adb(FIRST_PORT,"shell","pm","revoke","org.kidsphone.agent","android.permission.READ_PHONE_STATE")
            assert b"android.permission.READ_PHONE_STATE: granted=false" in await adb(
                FIRST_PORT,"shell","dumpsys","package","org.kidsphone.agent")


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
