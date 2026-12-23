"""Optional Android to Home Assistant device endpoint test on two disposable AVDs."""
import asyncio
import json
import hashlib
import os
import secrets
import tempfile
from pathlib import Path
import sys

import pytest

pytestmark = pytest.mark.skipif(os.getenv("KIDS_PHONE_PAIR_TEST") != "1", reason="requires two KidsPair AVDs")


async def adb(port, *args, data=None):
    process = await asyncio.create_subprocess_exec(
        "adb", "-s", f"emulator-{port}", *args, stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
    )
    stdout, _ = await asyncio.wait_for(process.communicate(data), 90)
    if process.returncode:
        raise RuntimeError(f"ADB operation failed on test port {port}")
    return stdout


async def write_pair_fixture(port, agent, payload):
    # Wait for the shell exit status. exec-in can return while the file is empty.
    command = (f"run-as {agent} sh -c 'umask 077; mkdir -p files && "
               "cat > files/pair-next && wc -c < files/pair-next && mv files/pair-next files/pair-test'")
    count = await adb(port, "shell", "-T", command, data=payload)
    if count.strip() != str(len(payload)).encode():
        raise RuntimeError("Incomplete Android pairing fixture")


@pytest.mark.asyncio
async def test_pair(tmp_path):
    if folder := os.getenv("KIDS_PHONE_REPAIR_UPGRADE_DIR"):
        from scripts.platform_descriptor import descriptor
        assert os.getenv("KIDS_PHONE_REPAIR_TEST") == "1" and os.environ.get("KIDS_PHONE_ZIP")
        assert not os.environ.get("KIDS_PHONE_PLATFORM_DIR")
        update = Path(folder)
        archive = Path(os.environ["KIDS_PHONE_ZIP"]).resolve()
        version = archive.stem.removeprefix("kids_phone-")
        before = await asyncio.to_thread(descriptor, *(
            archive.with_name(f"kids-phone-{app}-{version}-dev.apk") for app in ("agent", "launcher")))
        after = await asyncio.to_thread(descriptor, update/"agent.apk", update/"launcher.apk")
        assert after == json.loads((update/"update.json").read_text())
        assert after["version"] > before["version"] and after["signer"] == before["signer"]
    with tempfile.TemporaryDirectory(dir=tmp_path) as directory:
        source = Path(directory) / "source"
        source.mkdir()
        if os.getenv("KIDS_PHONE_AUTO_PAIR")=="1":
            await run_phase(source,"android")
            return
        for phase in ("android","android-resume"):
            await run_phase(source,phase)
        if os.getenv("KIDS_PHONE_RESTORE_TEST")=="1":
            if os.getenv("KIDS_PHONE_CORE_BACKUP")=="encrypted":
                # Core must have extracted a new configuration, including the private
                # fixture identifier and an automatic hold, without a manual marker.
                target, = (p for p in Path(directory).iterdir() if p != source)
                assert (target/"kids_phone_backup_hold").is_file()
                assert not (target/"kids_phone_restore").exists()
                assert (target/".android-pair-test").read_bytes() == (source/".android-pair-test").read_bytes()
            else:
                target = source
                (target/".restore-snapshot").replace(target/".storage"/"kids_phone.household")
                (target/"kids_phone_restore").touch()
            await run_phase(target,"android-restore")


async def run_phase(tmp_path,phase):
    process=await asyncio.create_subprocess_exec(
        sys.executable,str(Path(__file__).with_name("live_home.py")),
        str(tmp_path),phase,stdout=asyncio.subprocess.PIPE,stderr=asyncio.subprocess.STDOUT)
    try:
        output,_=await asyncio.wait_for(process.communicate(),360)
    except asyncio.TimeoutError:
        process.terminate()
        await process.wait()
        raise
    if process.returncode or b"PASS live Home Assistant" not in output or b" ERROR " in output:
        import re
        frames=re.findall(rb'(?:test_pairing.py|live_home.py)", line [0-9]+|PairingTest.kt:[0-9]+|[a-zA-Z.]+Exception|[a-zA-Z.]+Error|Process crashed|INSTRUMENTATION_FAILED',output)
        raise RuntimeError(f"Device integration failed at {frames[-5:]}")


async def exercise(hass,admin,ca,server_port,run,resume,restoring=False):
    ports=os.getenv("KIDS_PHONE_PAIR_PORTS","5586,5588")
    if ports not in ("5586,5588","5590,5588","5586,5590"):
        raise ValueError("Use two distinct dedicated KidsPair ports")
    a,b=map(int,ports.split(","))
    relock=os.getenv("KIDS_PHONE_UPDATE_RELOCK")=="1"
    reboot_update=os.getenv("KIDS_PHONE_UPDATE_REBOOT")=="1"
    if reboot_update and (not relock or not __debug__):
        raise RuntimeError("Update reboot requires managed relock and enabled checks")
    consent=os.getenv("KIDS_PHONE_UPDATE_CONSENT")=="1"
    consent_reboot=os.getenv("KIDS_PHONE_UPDATE_CONSENT_REBOOT")=="1"
    if consent_reboot and (not consent or not __debug__):
        raise RuntimeError("Consent reboot requires ordinary installation consent and enabled checks")
    live=os.getenv("KIDS_PHONE_EXCEPTION_TEST")=="1"
    idle=os.getenv("KIDS_PHONE_EXCEPTION_IDLE")=="1"
    if idle and not live:
        raise RuntimeError("Idle expiry needs the managed exceptions exercise")
    assert sum((live,consent,relock))<=1
    if live:
        assert os.getenv("KIDS_PHONE_GUARD_TEST")!="1" and os.getenv("KIDS_PHONE_INSTALL_FIXTURE")!="1"
    if consent or relock:
        assert os.environ.get("KIDS_PHONE_PLATFORM_DIR") and os.environ.get("KIDS_PHONE_ZIP")
        assert os.getenv("KIDS_PHONE_GUARD_TEST")!="1"
    for port in (a, b):
        assert (await adb(port, "emu", "avd", "name")).splitlines()[0] == b"KidsPair"
        assert (await adb(port, "shell", "getprop", "sys.boot_completed")).strip() == b"1"

    async def installed(port,app):
        path=(await adb(port,"shell","pm","path",f"org.kidsphone.{app}")).decode().strip().removeprefix("package:")
        if not path.startswith("/data/app/") or not path.endswith("/base.apk"):
            raise RuntimeError("Unexpected test package path")
        import re
        if not re.fullmatch(r"/[a-zA-Z0-9._+/=~-]+",path): raise RuntimeError("Unsafe test package path")
        return (await adb(port,"shell","sha256sum",path)).split()[0].decode()

    upgrade = os.getenv("KIDS_PHONE_REPAIR_UPGRADE_DIR")
    if upgrade:
        update = Path(upgrade).resolve()
        versions = json.loads((update/"update.json").read_text())

    async def abandon_pair(port, update, apps):
        """Cancel a fully written multi-package session before either APK is committed."""
        import re
        before = {app: await installed(port, app) for app in apps}

        async def create(*options):
            result = await adb(port, "shell", "pm", "install-create", "-r", *options)
            match = re.fullmatch(rb"Success: created install session \[([0-9]+)\]", result.strip())
            if not match:
                raise RuntimeError("Expected a new disposable install session")
            return match[1].decode("ascii")

        async def abandon(session):
            result = await adb(port, "shell", "pm", "install-abandon", session)
            assert result.strip() == b"Success"

        parent = await create("--multi-package")
        try:
            for app in apps:
                data = await asyncio.to_thread((update / f"{app}.apk").read_bytes)
                assert hashlib.sha256(data).hexdigest() == versions[app + "Sha256"]
                assert before[app] != versions[app + "Sha256"]
                child = await create("-S", str(len(data)))
                try:
                    result = await adb(port, "shell", "-T", "pm", "install-write", "-S",
                                       str(len(data)), child, "base.apk", "-", data=data)
                    assert result.strip() == f"Success: streamed {len(data)} bytes".encode()
                    attached = await adb(port, "shell", "pm", "install-add-session", parent, child)
                    assert attached.strip() == b"Success"
                except BaseException:
                    await abandon(child)
                    raise
        finally:
            await abandon(parent)
        for app in apps:
            assert await installed(port, app) == before[app]

    async def require_disposable(port):
        if (await adb(port, "shell", "getprop", "ro.kernel.qemu")).strip() != b"1" or (
            await adb(port, "emu", "avd", "name")).splitlines()[:1] != [b"KidsPair"]:
            raise RuntimeError("Expected disposable KidsPair emulator")
        accounts = await adb(port, "shell", "dumpsys", "account")
        if [line.strip() for line in accounts.splitlines() if line.strip().startswith(b"Accounts:")] != [b"Accounts: 0"]:
            raise RuntimeError("Expected account-free emulator")

    for port in (a,b):
        await require_disposable(port)
        packages=set((await adb(port,"shell","pm","list","packages","-3")).splitlines())
        expected={b"package:org.kidsphone.agent",b"package:org.kidsphone.agent.test"}
        allowed=expected|{b"package:org.kidsphone.launcher",b"package:org.kidsphone.launcher.test",
                          b"package:org.example.kidsfixture"}
        if not expected<=packages<=allowed:
            raise RuntimeError("Use dedicated KidsPair emulators with only the test packages")

    async def replace_pair(port):
        # The Android installer approval path has a separate test.
        apps = ("agent", "launcher")
        await require_disposable(port)
        await abandon_pair(port, update, apps)
        await adb(port, "install-multi-package", "-r", *(str(update/f"{app}.apk") for app in apps))
        for app in apps:
            assert await installed(port, app) == versions[app+"Sha256"]

    if os.environ.get("KIDS_PHONE_ZIP"):
        archive=Path(os.environ["KIDS_PHONE_ZIP"]).resolve()
        version=archive.stem.removeprefix("kids_phone-")
        for app in ("agent","launcher"):
            apk=archive.with_name(f"kids-phone-{app}-{version}-dev.apk")
            expected=hashlib.sha256(await asyncio.to_thread(apk.read_bytes)).hexdigest()
            if upgrade and restoring:
                expected = versions[app+"Sha256"]
            for port in (a,b):
                actual=await installed(port,app)
                if actual!=expected: raise RuntimeError(f"Install the packaged {app} on KidsPair {port}")

    target=f"tcp:{server_port}"
    forwarded = []

    async def forward(port,endpoint):
        await adb(port,"reverse","--no-rebind",endpoint,target)
        forwarded.append((port,endpoint))

    async def disconnect(port,endpoint):
        await adb(port,"reverse","--remove",endpoint)
        forwarded.remove((port,endpoint))

    async def step(port, op, *, trust=ca, **values):
        payload = json.dumps(dict(run=run, scheduleLive=live and port==a, relock=relock and port==a, consent=consent and port==a, ca=trust.cert_pem.bytes().decode(), **values)).encode()
        await write_pair_fixture(port, "org.kidsphone.agent", payload)
        result = await adb(port, "shell", "am", "instrument", "-w", "-e", "class",
                           "org.kidsphone.agent.PairingTest", "-e", "pairStep", op,
                           "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
        if op in ("repairStop", "installStop", "installClaimStop", "platformStop"):
            # Recovery checks the persisted interruption marker in a new process.
            assert b"Process crashed" in result and b"OK (1 test)" not in result
            return
        if b"OK (1 test)" not in result:
            import re
            locations = re.findall(rb"PairingTest.kt:[0-9]+|[a-zA-Z.]+Exception|[a-zA-Z.]+Error", result)
            # Android can terminate instrumentation when replacing its own target.
            # The caller still requires both exact installed hashes and a fresh process.
            if op=="platformInstall" and not locations and b"Process crashed" in result:
                return
            if b"Process crashed" in result: locations.append(b"Process crashed")
            if b"INSTRUMENTATION_FAILED" in result: locations.append(b"INSTRUMENTATION_FAILED")
            raise RuntimeError(f"Pair step {op} failed {locations[:2]}")

    async def locked_foreground(component, seconds):
        deadline=asyncio.get_running_loop().time()+seconds
        while asyncio.get_running_loop().time()<deadline:
            tasks=await adb(a,"shell","dumpsys","activity","activities")
            if b"mLockTaskModeState=LOCKED" in tasks and any(
                    component in line and b"ResumedActivity" in line for line in tasks.splitlines()):
                return
            await asyncio.sleep(.2)
        raise AssertionError("Expected locked foreground activity")

    async def offline_app():
        fixture=b"org.example.kidsfixture/"
        if not idle:
            await asyncio.gather(step(a,"offlineApp"),locked_foreground(fixture,20))
            return
        await require_disposable(a)
        if b"org.kidsphone.agent/.Admin" not in await adb(a,"shell","dpm","list-owners"):
            raise RuntimeError("Expected disposable Agent owner")
        async def shell(*args):
            return (await adb(a,"shell",*args)).strip()

        # The Agent step checks permission, dialer retention and lock task at expiry.
        # Leave the screen off until the step has finished so waking cannot cause expiry.
        task=asyncio.create_task(step(a,"offlineApp"))
        try:
            await locked_foreground(fixture,20)
            await shell("dumpsys","battery","unplug")
            await shell("input","keyevent","KEYCODE_SLEEP")
            await shell("cmd","deviceidle","force-idle")
            assert await shell("cmd","deviceidle","get","deep")==b"IDLE"
            tasks=await shell("dumpsys","activity","activities")
            packages=tasks.partition(b"mLockTaskPackages")[2].partition(b"\n\n")[0]
            assert b"mLockTaskModeState=LOCKED" in tasks and fixture.partition(b"/")[0] in packages
            assert not task.done()
            await task
            assert await shell("cmd","deviceidle","get","deep")==b"IDLE"
            assert b"mWakefulness=Asleep" in await shell("dumpsys","power")
        finally:
            await asyncio.gather(task,return_exceptions=True)
            await shell("cmd","deviceidle","unforce")
            await shell("dumpsys","battery","reset")
            await shell("input","keyevent","KEYCODE_WAKEUP")
            await shell("wm","dismiss-keyguard")

    async def code(child):
        qr = await admin("pair", child=child, hosts=["https://127.0.0.1:18463","https://127.0.0.1:18464"])
        return qr["qr"].split(",", 1)[1]

    try:
        for port in (a,b):
            await forward(port,"tcp:18463")
            await forward(port,"tcp:18464")
        if restoring:
            hold=(await admin("read"))["restoreHold"]
            assert hold["phones"]==2
            root=Path(hass.config.config_dir)
            if os.getenv("KIDS_PHONE_CORE_BACKUP")=="encrypted":
                assert not hold["marker"] and not await asyncio.to_thread((root/"kids_phone_backup_hold").exists)
            else:
                assert hold["marker"]
                await asyncio.to_thread((root/"kids_phone_restore").rename,root/".used-marker")
            await admin("restore_resume",session=hold["session"],expectedRevision=hold["revision"],confirm=True)
            hass.states.async_set("zone.test","0",{"latitude":0,"longitude":0,"radius":125})
            await step(b,"restoreHeld")
            snapshot=await admin("read")
            identities={d["child"]:key for key,d in snapshot["restorePhones"].items()}
            newer=snapshot["restorePhones"][identities["B"]]["revision"]
            assert newer>hold["revision"] and not snapshot["devices"]
            code_bytes=await adb(b,"exec-out","run-as","org.kidsphone.agent","cat","files/fixture-confirm")
            await admin("restore_confirm",device=identities["B"],code=code_bytes.decode(),
                        expectedRevision=snapshot["revision"])
            await step(b,"restoreResumed",weekday=20,weekend=90)
            await step(b,"sync",expected=20)
            after=await admin("read")
            assert set(after["devices"])=={identities["B"]} and after["revision"]>newer
            assert after["devices"][identities["B"]]["status"]["revision"]==after["revision"]
            await admin("restore_discard",device=identities["A"],expectedRevision=after["revision"],confirm=True)
            await step(a,"revoked")
            return
        if not resume:
            await admin("family", numbers=["+1"+"2025550100"])
            await admin("child", name="A", profile="Young Kids")
            await admin("child", name="B", profile="Young Kids", overrides={"weekday": 20, "appMinutes":{"org.example.reader":7}})
            first = await code("A")
            # Fail the HTTP response only after the real integration committed the phone.
            # The second endpoint then sees a consumed ticket. Resume in a new process.
            from aiohttp import web
            from unittest.mock import patch
            original=web.json_response
            if os.getenv("KIDS_PHONE_AUTO_PAIR")=="1":
                # Approve only after a pending check. No further action on the phone.
                ready=asyncio.Event()
                def observe_pair(data=None, **kwargs):
                    nonlocal proof
                    if isinstance(data,dict) and "confirmation" in data:
                        proof=data["confirmation"]
                    elif data=={"pending":True} and proof:
                        ready.set()
                    return original(data,**kwargs)
                proof=None
                async def approve():
                    await asyncio.wait_for(ready.wait(),45)
                    assert len(proof)==8 and proof.isascii() and proof.isdigit()
                    phone_id,=(await admin("read"))["devices"]
                    await admin("confirm",device=phone_id,confirmation=proof)
                    for _ in range(40):
                        snapshot=await admin("read")
                        status=snapshot["devices"][phone_id].get("status") or {}
                        if status.get("revision")==snapshot["revision"]:
                            assert status["parent"] is True
                            await adb(a,"shell","run-as","org.kidsphone.agent","touch","files/receipt-"+run)
                            return
                        await asyncio.sleep(0.5)
                    raise RuntimeError("Home Assistant did not receive the saved settings revision")
                with patch.object(web,"json_response",observe_pair):
                    await asyncio.gather(step(a,"autoPair",png=first),approve())
                return
            interrupted=False
            def interrupt(data=None, **kwargs):
                nonlocal interrupted
                if not interrupted and isinstance(data,dict) and "confirmation" in data:
                    interrupted=True
                    return web.Response(status=503)
                return original(data,**kwargs)
            with patch.object(web,"json_response",interrupt):
                await step(a,"interrupted",png=first)
            assert interrupted
            await step(b,"replay",png=first)
            return
        pending,=(await admin("read"))["devices"].values()
        assert not pending["confirmed"] and "challenge" not in pending
        if upgrade:
            await replace_pair(a)
        await step(a,"recover")
        await step(b, "pair", png=await code("B"))
        devices = {dev["child"]: uid for uid,dev in (await admin("read"))["devices"].items()}
        assert set(devices) == {"A","B"}
        for child,port in (("A",a),("B",b)):
            confirmation=await adb(port,"exec-out","run-as","org.kidsphone.agent","cat","files/fixture-confirm")
            await admin("confirm", device=devices[child], confirmation=confirmation.decode())
        if os.getenv("KIDS_PHONE_TEXT_OVERRIDE_TEST")=="1":
            empty={"numbers":[],"groups":[]}
            for child,port in (("A",a),("B",b)):
                day=int((await adb(port,"shell","date","+%u")).strip())
                def rule(name,days,allow):
                    return dict(name=name,days=days,start="",end="",zone="",
                                send="all" if allow else empty,receive=empty if allow else "all")
                await admin("text_plan",child=child,expectedRevision=(await admin("read"))["revision"],
                            rules=[rule("Temporary",str((day+2)%7+1),child=="A"),
                                   rule("Everyday","daily",child=="B")])
            for child in ("A","B"):
                await admin("text_plan",child=child,minutes=1,index=0,
                            expectedRevision=(await admin("read"))["revision"])
            await asyncio.gather(step(a,"manualText",sending=True),step(b,"manualText",sending=False))
            for port in (a,b):
                for local in ("tcp:18463","tcp:18464"):
                    await disconnect(port,local)
            await asyncio.gather(step(a,"offlineText",sending=True),step(b,"offlineText",sending=False))
            return
        if os.getenv("KIDS_PHONE_STUDIO_TEST")=="1":
            async def configure(**changes):
                await admin("studio",expectedRevision=(await admin("read"))["revision"],**changes)
            # The nested operation uses the same name as the WebSocket operation.
            await configure(op="period",item=dict(name="School",days=[1,2,3,4,5],
                                                 start="08:00",end="15:00",priority=1))
            key,=(await admin("read"))["studio"]["periods"]
            everyday=dict(contacts="1",messages="1",required="1",background="1",
                          optional="1",settings="0",calendars="1")
            await configure(op="assign",child="A",rows={"everyday":everyday,key:dict(
                messages="2",settings="2",calendars="0",optional="0")})
            await step(a,"studio")
            await step(b,"studioSibling")
            snapshot=await admin("read")
            assert set(snapshot["studioReports"])=={devices["A"]}
            report=snapshot["studioReports"][devices["A"]]
            assert report["revision"]==snapshot["revision"]
            assert "com.apple.android.music" in report["apps"]
            for local in ("tcp:18463","tcp:18464"):
                await disconnect(a,local)
            await step(a,"studioOffline")
            return
        from homeassistant.helpers import entity_registry, device_registry
        entry=hass.config_entries.async_entries("kids_phone")[0]
        device=device_registry.async_get(hass).async_get_or_create(
            config_entry_id=entry.entry_id, identifiers={("mobile_app","demo")})
        registry=entity_registry.async_get(hass)
        def entity(domain):
            return registry.async_get_or_create(domain,"mobile_app","demo_"+domain,
                device_id=device.id,config_entry=entry).entity_id
        tracker=entity("device_tracker")
        sensor=entity("sensor")
        hass.states.async_set(tracker,"home",{"latitude":0,"longitude":0})
        hass.states.async_set(sensor,"unavailable")
        await admin("companion",device=devices["A"],tracker=tracker)
        report=(await admin("read"))["devices"][devices["A"]]
        assert report["companionHealth"]["tracker"]["status"]=="recent"
        assert report["companionHealth"]["sensors"]==[{"status":"unavailable"}]
        assert "latitude" not in str(report)
        await step(a, "sync", expected=60)
        hass.states.async_set("zone.test","0",{"latitude":0,"longitude":0,"radius":125})
        await admin("profile", name="Young Kids", settings={"weekday": 40, "zones":["zone.test"],
                                                            "appMinutes":{"org.example.reader":17},
                                                            "breaks":[dict(days=[1,3],start="16:00",end="16:30")],
                                                            "apps":{"com.android.settings":"hide",
                                                                    "org.example.uninstalled":"block"},
                                                            "school":{"zone":"zone.test"}})
        # Both forwarding routes are live. Trust an unrelated CA while a new revision is waiting.
        import trustme
        from unittest.mock import patch
        household=type(hass.data["kids_phone"])
        phone=household.phone
        arrivals=0
        def observe(instance,*args,**kwargs):
            nonlocal arrivals
            arrivals+=1
            return phone(instance,*args,**kwargs)
        with patch.object(household,"phone",observe):
            await step(a,"offline",expected=60,trust=trustme.CA())
            await step(a,"credentialUnavailable")
            assert arrivals==0
            await disconnect(a,"tcp:18463")
            await disconnect(a,"tcp:18464")
            await step(a,"offline",expected=60)
            await forward(a,"tcp:18464")
            await step(a,"sync",expected=40)
            assert arrivals==1
        await forward(a,"tcp:18463")
        await disconnect(a,"tcp:18464")
        await step(a,"sync",expected=40)
        await step(b, "sync", expected=20)
        if os.getenv("KIDS_PHONE_DIRECTORY_TEST")=="1":
            async def directory(action,**fields):
                await admin("directory",action=action,expectedRevision=(await admin("read"))["revision"],**fields)

            async def check_books(country,personal=False,shared=False):
                await asyncio.gather(step(a,"directoryCheck",country=country,approved=personal or shared),
                                     step(b,"directoryCheck",country=country,approved=shared))

            await directory("country",country="US")
            await check_books("US")
            # Lose every acknowledgement after HA saves the suggestion. Decline
            # before restarting the Agent, then deliberately resubmit the same number.
            from aiohttp import web
            from unittest.mock import patch
            normal_response=web.json_response
            def lose_receipt(data=None, **kwargs):
                if isinstance(data,dict) and "contactReceipt" in data:
                    return web.Response(status=503)
                return normal_response(data,**kwargs)
            with patch.object(web,"json_response",lose_receipt):
                await step(a,"directoryLost")
            lost,=(await admin("read"))["suggestions"]
            await directory("decline",request=lost)
            await step(a,"directoryRetry")
            assert not (await admin("read"))["suggestions"]
            submit=asyncio.create_task(step(a,"directorySubmit"))
            try:
                for _ in range(80):
                    if submit.done():
                        await submit
                        raise RuntimeError("Contact step finished before approval")
                    if f"pending-{run}".encode() in (await adb(a,"shell","run-as","org.kidsphone.agent","ls","cache")).splitlines():
                        break
                    await asyncio.sleep(.25)
                else:
                    raise RuntimeError("Phone did not confirm pending contact")
                snapshot=await admin("read")
                request,item=next(iter(snapshot["suggestions"].items()))
                assert item==dict(name="Example",number="+1"+"2025550191",address="Sample Street",child="A")
                await step(b,"directoryCheck",country="US",approved=False)
                await directory("save",request=request,family=False,groups=["Friends"],**item)
                await submit
            finally:
                await asyncio.gather(submit,return_exceptions=True)
            received=await admin("read")
            assert received["devices"][devices["A"]]["status"]["revision"]==received["revision"]
            assert received["devices"][devices["B"]]["status"]["revision"]<received["revision"]
            assert {v["child"]:v["receipt"] for v in received["contactReports"]}=={"A":"current","B":"pending"}
            updates=await admin("access",reports=True,phoneStamp=snapshot["reportStamp"])
            assert updates["revision"]==received["revision"]
            for device in devices.values():
                assert updates["phoneReports"][device]["status"]==received["devices"][device]["status"]
            await check_books("US",personal=True)
            snapshot=await admin("read")
            assert not snapshot["suggestions"]
            entry,=snapshot["directory"]["entries"]
            await directory("country",country="GB")
            await check_books("GB",personal=True)
            await directory("save",id=entry["id"],family=True,groups=["Friends"],**item)
            await check_books("GB",shared=True)
            await directory("remove",child="A",id=entry["id"])
            await check_books("GB")
            # Each phone reports its prior revision on the request that downloads the removal.
            pending=await admin("read")
            assert [v["receipt"] for v in pending["contactReports"]]==["pending"]*2
            for device in devices.values():
                status=pending["devices"][device]["status"]
                assert status["revision"]<pending["revision"] and "apps" not in status
            await asyncio.gather(step(a,"sync",expected=40),step(b,"sync",expected=20))
            applied=await admin("read")
            assert [v["receipt"] for v in applied["contactReports"]]==["current"]*2
            for device in devices.values():
                assert applied["devices"][device]["status"]["revision"]==applied["revision"]
        if os.getenv("KIDS_PHONE_ACCOUNT_TEST")=="1":
            await step(b,"sync",expected=20)
            phone=devices["B"]
            checks=(await admin("read"))["devices"][phone]["accountChecks"]
            assert checks["google"] and not checks["restricted"] and not checks["otherAdmin"]
            for kind in ("personal","workspace","school","supervised"):
                await admin("account_setup",device=phone,expectedId="",kind=kind,action="add",
                            email="sample@example.org",reviewed=True)
                await step(b,"accountSetup",kind=kind)
                result=(await admin("read"))["devices"][phone]["accountSetup"]
                assert result["stage"]=="cancelled"
                await admin("account_setup",device=phone,action="cancel",expectedId=result["id"])
        if os.getenv("KIDS_PHONE_ROLE_TEST")=="1":
            # Only the disposable ordinary sibling changes defaults. Observe the
            # actual HTTPS status received by Home Assistant on every transition.
            launcher="org.kidsphone.launcher"
            role="android.app.role.SMS"
            keys={"sms","smsRead","smsReceive","smsSend"}
            async def sms_report():
                await step(b, "sync", expected=20)
                snapshot=await admin("read")
                status=snapshot["devices"][devices["B"]]["status"]
                assert status["revision"]==snapshot["revision"]
                return {k:status[k] for k in keys if k in status}
            assert (await adb(b,"shell","getprop","ro.kernel.qemu")).strip()==b"1"
            assert b"no owners" in await adb(b,"shell","dpm","list-owners")
            accounts=await adb(b,"shell","dumpsys","account")
            assert [line.strip() for line in accounts.splitlines()
                    if line.strip().startswith(b"Accounts:")]==[b"Accounts: 0"]
            # Restore the original test launcher even if the status check fails.
            async def default_home():
                result=await adb(b,"shell","cmd","package","resolve-activity","--brief",
                                 "-a","android.intent.action.MAIN","-c","android.intent.category.HOME")
                return result.decode().splitlines()[-1].strip().split("/")[0]
            original_home=await default_home()
            assert original_home in {"com.google.android.apps.nexuslauncher","com.android.launcher3"}
            async def set_home(package):
                await adb(b,"shell","cmd","package","set-home-activity",package)
                for _ in range(30):
                    if await default_home()==package:
                        return
                    await asyncio.sleep(.2)
                raise RuntimeError("Default Home did not change")
            async def check_home(expected):
                await step(b,"sync",expected=20)
                status=(await admin("read"))["devices"][devices["B"]]["status"]
                assert status["home"] is expected
            await check_home(False)
            try:
                await set_home(launcher)
                await check_home(True)
            finally:
                await set_home(original_home)
            await check_home(False)
            async def check_access(phase):
                output=await adb(b,"shell","am","instrument","-w","-e","smsReport",phase,
                    "-e","class","org.kidsphone.agent.SmsReportTest",
                    "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
                assert b"OK (1 test)" in output
            await check_access("withdrawn")
            assert (await sms_report())["sms"] is False
            await adb(b,"shell","cmd","role","add-role-holder",role,launcher)
            try:
                await check_access("ready")
                assert await sms_report()==dict.fromkeys(keys,True)
                for permission,key in (("SEND_SMS","smsSend"),("RECEIVE_SMS","smsReceive"),("READ_SMS","smsRead")):
                    await adb(b,"shell","pm","revoke",launcher,"android.permission."+permission)
                    try:
                        await check_access(key)
                        observed=[]
                        def capture(instance,device,proof,body):
                            if device==devices["B"]:
                                observed.append(body["status"].get(key))
                            return phone(instance,device,proof,body)
                        with patch.object(household,"phone",capture):
                            delivered=await sms_report()
                        await check_access(key)
                        assert observed==[False]
                        assert delivered[key] is False
                    finally:
                        await adb(b,"shell","pm","grant",launcher,"android.permission."+permission)
                    await check_access("ready")
                    assert await sms_report()==dict.fromkeys(keys,True)
            finally:
                await adb(b,"shell","cmd","role","remove-role-holder",role,launcher)
            await check_access("withdrawn")
            assert (await sms_report())["sms"] is False
            await adb(b,"shell","pm","disable-user","--user","0",launcher)
            try:
                await check_access("missing")
                assert await sms_report()=={}
            finally:
                await adb(b,"shell","pm","default-state","--user","0",launcher)
            assert (await sms_report())["sms"] is False
            assert (await admin("read"))["devices"][devices["A"]]["status"]["sms"] is False
        if os.getenv("KIDS_PHONE_REPAIR_TEST")=="1":
            from aiohttp import web
            original = web.json_response
            phone_b = devices["B"]
            revision = (await admin("read"))["revision"]
            repair = await admin("repair_begin", device=phone_b, expectedRevision=revision, expectedId="")
            await step(b, "repairStage", png=repair["qr"].split(",", 1)[1])
            await step(b, "repairWait")
            confirmation = await adb(b, "exec-out", "run-as", "org.kidsphone.agent", "cat", "files/fixture-confirm")
            result = await admin("repair_confirm", device=phone_b, expectedRevision=revision,
                                 expectedId=repair["id"], code=confirmation.decode())
            assert result["ok"]
            # Lose both HTTPS responses after approval. A fresh process must retry safely.
            lost = 0
            def interrupt_probe(data=None, **kwargs):
                nonlocal lost
                if data == {"repairReady": True}:
                    lost += 1
                    return web.Response(status=503)
                return original(data, **kwargs)
            with patch.object(web, "json_response", interrupt_probe):
                await step(b, "repairWait")
            assert lost == 2
            if upgrade:
                await replace_pair(b)
                probes = 0
                def interrupt_memory_retry(data=None, **kwargs):
                    nonlocal probes
                    if data == {"repairReady": True}:
                        probes += 1
                        if probes in (2, 3):
                            return web.Response(status=503)
                    return original(data, **kwargs)
                with patch.object(web, "json_response", interrupt_memory_retry):
                    await step(b, "repairInterrupted", png=repair["qr"].split(",", 1)[1])
                assert probes == 4
                assert not (await admin("read"))["devices"][phone_b].get("status")
                await step(b, "repairStop")
                lost = 0
                with patch.object(web, "json_response", interrupt_probe):
                    await step(b, "repairRetry")
                assert lost == 2
                assert not (await admin("read"))["devices"][phone_b].get("status")
                await step(b, "fallbackResumed")
                # Lose both staged copies after a second owner approval. Only a
                # fresh owner decision can restore this synthetic registration.
                async def approve_repair(op):
                    current = (await admin("read"))["revision"]
                    ticket = await admin("repair_begin", device=phone_b, expectedRevision=current, expectedId="")
                    await step(b, op, png=ticket["qr"].split(",", 1)[1])
                    code = await adb(b, "exec-out", "run-as", "org.kidsphone.agent", "cat", "files/fixture-confirm")
                    reply = await admin("repair_confirm", device=phone_b, expectedRevision=current,
                                        expectedId=ticket["id"], code=code.decode())
                    assert reply["ok"]
                    return ticket["qr"].split(",", 1)[1]

                consumed = await approve_repair("repairStage")
                await step(b, "repairLost", png=consumed)
                await approve_repair("repairRestage")
                await step(b, "repairResumed")
            else:
                await step(b, "repairResumed")
            await step(b, "sync", expected=20)
        if upgrade:
            reports = (await admin("read"))["devices"]
            for phone in devices.values():
                for app in ("agent", "launcher"):
                    assert reports[phone]["status"][app] == versions["version"]
        events=[]
        async def capture(event):
            events.append(dict(event.data))
        unsubscribe=hass.bus.async_listen("kids_phone_request_pending",capture)
        assert (await admin("read"))["requestEvents"] is False
        await admin("request_events",denied=True,enabled=True)
        observations=(await admin("read"))["devices"][devices["A"]]
        assert observations["status"]["apps"]=={"com.android.settings":"limited",
                                               "org.example.uninstalled":"missing"}
        if observations["status"]["owner"]:
            assert observations["schoolConfigured"] and observations["status"]["schoolAccess"] is False
        assert observations["appMinutesConfigured"] and observations["status"]["appMinutes"] is False
        assert "usage" not in observations["status"]
        assert observations["breaksConfigured"] and observations["status"]["scheduleBreaks"] is True
        assert observations["requestedApps"]["org.example.uninstalled"]=="block"
        assert observations["status"]["appPause"] is True
        before=await admin("read")
        await admin("pause_rule",child="A",expectedId="",expectedUntil=0,expectedRevision=before["revision"],package="*",minutes=15)
        rule=(await admin("read"))["children"]["A"]["pauseRule"]
        await hass.services.async_call("kids_phone","pause_apps",{"rule":rule["id"]},blocking=True)
        await step(a,"pause",paused=True)
        await step(b,"pause",paused=False)
        await step(a,"pause",paused=True)
        snapshot=await admin("read")
        assert snapshot["devices"][devices["A"]]["pauseStatus"]=="reported"
        assert "pauseStatus" not in snapshot["devices"][devices["B"]]
        until=snapshot["children"]["A"]["pauseRule"]["until"]
        await admin("pause_stop",child="A",expectedId=rule["id"],until=until)
        await step(a,"pause",paused=False)
        await step(a,"pause",paused=False)
        assert (await admin("read"))["devices"][devices["A"]]["pauseStatus"]=="idle"
        # Retain existing household limits without advertising active time features.
        assert (await admin("read"))["devices"][devices["B"]]["rewardStatus"]=="unsupported"
        await admin("reward_arm",expected_error="invalid_request",child="B",device=devices["B"],expectedId="",
                    expectedRevision=before["revision"],minutes=5)
        await step(a, "request")
        rid, = (await admin("read"))["requests"]
        await admin("decision", id=rid, approve=True, minutes=1)
        await step(a, "accept")
        await step(a, "request")
        request, = (key for key,value in (await admin("read"))["requests"].items()
                    if value["kind"]=="unlock" and value["state"]=="pending")
        await admin("decision", id=request, approve=True, minutes=2)
        await admin("child",name="A",profile="Young Kids",overrides={"onlineMinutes":1})
        await step(a, "shortenedApproval")
        await step(a, "request")
        pending, = (key for key, row in (await admin("read"))["parentRequests"].items()
                    if row["state"]=="pending")
        await admin("decision", id=pending, approve=True, minutes=1)
        approved=(await admin("read"))["parentRequests"][pending]
        await admin("withdraw_unlock", id=pending,
                    **{k:approved[k] for k in ("child","device","until","minutes")})
        await step(a, "withdrawnApproval")
        assert not events
        await admin("request_events",enabled=True)
        number="+1"+"2025550102"
        await admin("child",name="A",profile="Young Kids",overrides={
            "requests":{"contact":{"enabled":True,"minutes":5}}})
        await step(a,"askContact",number=number)
        pending=(await admin("read"))["requests"]
        contact_id,=(key for key,r in pending.items() if r["kind"]=="contact" and r["state"]=="pending")
        assert pending[contact_id]["number"]==number
        assert events==[{"kind":"contact"}]
        await admin("decision",id=contact_id,approve=True,minutes=5)
        await step(a,"grantContact",number=number)
        await step(b,"noContact",number=number)
        unsubscribe()
        await admin("request_events",enabled=False)
        await admin("child",name="A",profile="Young Kids",overrides={
            "weekdayStart":"00:00","weekendStart":"00:00","end":"23:59",
            "breaks":[dict(days=list(range(1,8)),start="00:00",end="23:59")],
            "apps":{"org.example.kidsfixture":"allow"},
            "requests":{"schedule":{"enabled":True,"minutes":5}, "contact":{"enabled":True,"minutes":5}}})
        # A new revision cancels the temporary grant without editing the family list.
        await step(a,"askSchedule",revoked=number)
        if live:
            await locked_foreground(b"org.kidsphone.launcher/.Home",10)
        pending=(await admin("read"))["requests"]
        schedule_id,=(key for key,r in pending.items() if r["kind"]=="schedule" and r["state"]=="pending")
        assert pending[schedule_id]["scope"] in ("break:0","late")
        await admin("decision",id=schedule_id,approve=True,minutes=1)
        await step(a,"grantSchedule")
        if live:
            await disconnect(a,"tcp:18463")
            await locked_foreground(b"org.kidsphone.launcher/.Home",5)
            # Observe from outside instrumentation so restarting the agent
            # cannot invalidate the observer's Android UiAutomation connection.
            await asyncio.gather(step(a,"offlineSchedule"),
                                 locked_foreground(b"org.example.kidsfixture/",20))
            await locked_foreground(b"org.kidsphone.launcher/.Home",5)
            await forward(a,"tcp:18463")
            app="org.example.kidsfixture"
            settings={"weekdayStart":"00:00","weekendStart":"00:00","end":"23:59",
                      "apps":{app:"ask"},"requests":{"app":{"enabled":True,"minutes":5}}}
            await admin("child",name="A",profile="Young Kids",overrides=settings)
            await step(a,"askApp")
            await locked_foreground(b"org.kidsphone.launcher/.Home",10)
            pending=(await admin("read"))["requests"]
            rid,=(key for key,r in pending.items() if r["kind"]=="app" and r["state"]=="pending")
            assert pending[rid]["package"]==app
            await admin("decision",id=rid,approve=True,minutes=1)
            await step(a,"grantApp")
            await disconnect(a,"tcp:18463")
            await offline_app()
            await locked_foreground(b"org.kidsphone.launcher/.Home",5)
            await forward(a,"tcp:18463")
            await admin("child",name="A",profile="Young Kids",overrides=dict(settings,apps={app:"allow"}))
            await step(a,"withdrawAsk")
            await step(a,"releaseSchedule")
        await admin("child",name="A",profile="Young Kids",overrides={})
        if os.environ.get("KIDS_PHONE_INSTALL_FIXTURE")=="1":
            import base64
            import re
            fixture=Path(__file__).resolve().parents[1]/"android/fixture/build/outputs/apk/debug/fixture-debug.apk"
            tool=Path(os.environ["ANDROID_HOME"])/"build-tools"/"37.0.0"/"apksigner"
            verify=await asyncio.create_subprocess_exec(str(tool),"verify","--print-certs",str(fixture),
                stdout=asyncio.subprocess.PIPE,stderr=asyncio.subprocess.PIPE)
            output,_=await verify.communicate()
            assert verify.returncode==0
            cert,=re.findall(rb"certificate SHA-256 digest: ([0-9a-f]{64})",output)
            content=await asyncio.to_thread(fixture.read_bytes)
            pkg="org.example.kidsfixture"
            direct=os.environ.get("KIDS_PHONE_DIRECT_APK")=="1"
            if direct:
                await admin("child",name="A",profile="Young Kids",overrides={"apps":{pkg:"hide"}})
            else:
                await admin("child",name="A",profile="Young Kids",overrides={
                    "apps":{pkg:"install","org.example.hidden":"hide","com.android.settings":"install"},
                    "requests":{"install":{"enabled":True,"minutes":5}}})
                await step(a,"askInstall")
                pending=(await admin("read"))["requests"]
                rid,=(key for key,r in pending.items() if r["kind"]=="install" and r["state"]=="pending")
                assert pending[rid]["device"]==devices["A"] and pending[rid]["package"]==pkg
                await admin("decision",id=rid,approve=True,minutes=5)
                await step(a,"grantInstall")
                assert "apkApproval" not in (await admin("read"))["devices"][devices["A"]]
                assert not (await adb(a,"shell","pm","list","packages",pkg)).strip()
            async def approve_fixture():
                revision=(await admin("read"))["revision"]
                await admin("apk_approval",device=devices["A"],package=pkg,version=1,
                    sha256=hashlib.sha256(content).hexdigest(),signer=cert.decode(),expectedRevision=revision,
                    **({} if direct else {"expectedHandoff":rid}))
            await approve_fixture()
            if consent:
                assert direct and consent_reboot
                await require_disposable(a)
                await step(a,"apkExpiry",apk=base64.b64encode(content).decode())
                assert "apkApproval" not in (await admin("read"))["devices"][devices["A"]]
                assert not (await adb(a,"shell","pm","list","packages",pkg)).strip()
            else:
                await step(a,"installFull",apk=base64.b64encode(content).decode())
                assert "apkApproval" not in (await admin("read"))["devices"][devices["A"]]
                for port in (a,b):
                    assert not (await adb(port,"shell","pm","list","packages",pkg)).strip()
                await approve_fixture()
                await step(a,"installClaimStop",apk=base64.b64encode(content).decode())
                assert "apkApproval" not in (await admin("read"))["devices"][devices["A"]]
                if relock:
                    await adb(a,"shell","am","start","-n","org.kidsphone.launcher/.Home")
                    await locked_foreground(b"org.kidsphone.launcher/.Home",30)
                await step(a,"installClaimRecovered")
                for port in (a,b):
                    assert not (await adb(port,"shell","pm","list","packages",pkg)).strip()
                await approve_fixture()
                await step(a,"installStop",apk=base64.b64encode(content).decode())
                assert "apkApproval" in (await admin("read"))["devices"][devices["A"]]
                assert not (await adb(a,"shell","pm","list","packages",pkg)).strip()
                await step(a,"install",apk=base64.b64encode(content).decode())
                assert "apkApproval" not in (await admin("read"))["devices"][devices["A"]]
                assert (await adb(a,"shell","pm","path",pkg)).startswith(b"package:")
            assert not (await adb(b,"shell","pm","list","packages",pkg)).strip()
        if os.environ.get("KIDS_PHONE_GUARD_TEST")=="1":
            await admin("child",name="A",profile="Young Kids",overrides={"apps":{"com.android.settings":"allow"}})
            await step(a,"guards")
            device=(await admin("read"))["devices"][devices["A"]]
            status=device["status"]
            for key in ("owner","managed","kiosk","activityGuard","systemGuard"):
                assert status[key] is True, key
            assert status["parent"] is False
            assert device["requestedApps"]["com.android.settings"]=="allow"
            assert status["apps"]["com.android.settings"]=="reserved"
        if folder:=os.getenv("KIDS_PHONE_PLATFORM_DIR"):
            from aiohttp import web
            from unittest.mock import patch
            assert os.environ.get("KIDS_PHONE_ZIP")
            descriptor=json.loads((Path(folder)/"update.json").read_text())
            apps=("agent","launcher")
            async def pair(port):
                return {app:await installed(port,app) for app in apps}
            before=await pair(a)
            assert before==await pair(b)
            reports=(await admin("read"))["devices"]
            assert reports[devices["A"]]["status"]["pairedUpdates"] is True
            sibling=reports[devices["B"]]["status"]
            assert sibling["owner"] is False
            api=int(await adb(b,"shell","getprop","ro.build.version.sdk"))
            assert sibling["pairedUpdates"] is (api>=33)
            expected={app:descriptor[app+"Sha256"] for app in apps}
            for app in apps:
                content=await asyncio.to_thread((Path(folder)/(app+".apk")).read_bytes)
                assert hashlib.sha256(content).hexdigest()==expected[app]!=before[app]
                await adb(a,"exec-in",f"run-as org.kidsphone.agent sh -c 'umask 077; cat > files/platform-{app}.apk'",data=content)
            async def approve():
                await admin("platform_approval",device=devices["A"],
                            expectedRevision=(await admin("read"))["revision"],**descriptor)
            await approve()
            await step(a,"platformFull")
            assert await pair(a)==before and await pair(b)==before
            device=(await admin("read"))["devices"][devices["A"]]
            assert "platformApproval" not in device and device["lastPlatformClaim"]["reported"]
            await approve()
            original=web.json_response
            dropped=False
            def interrupt_claim(data=None,**kwargs):
                nonlocal dropped
                if isinstance(data,dict) and "platformClaimed" in data:
                    dropped=True
                    return web.Response(status=503)
                return original(data,**kwargs)
            with patch.object(web,"json_response",interrupt_claim):
                await step(a,"platformInterrupted")
            assert dropped and await pair(a)==before
            claim=(await admin("read"))["devices"][devices["A"]]["lastPlatformClaim"]
            assert claim["reported"] and claim["version"]==descriptor["version"]
            assert "platformApproval" not in (await admin("read"))["devices"][devices["A"]]
            if consent:
                await approve()
                await step(a,"platformCancel")
                assert await pair(a)==before and await pair(b)==before
                assert "platformApproval" not in (await admin("read"))["devices"][devices["A"]]
            async def interrupt_update(reboot):
                await require_disposable(a)
                owners=await adb(a,"shell","dpm","list-owners")
                if consent:
                    if not reboot or owners.strip()!=b"no owners":
                        raise RuntimeError("Expected disposable ordinary emulator")
                elif b"org.kidsphone.agent/.Admin" not in owners:
                    raise RuntimeError("Expected disposable KidsPair owner")
                await approve()
                await step(a,"platformPause" if consent else "platformStop")
                assert "platformApproval" not in (await admin("read"))["devices"][devices["A"]]
                assert await pair(a)==before
                routes=[endpoint for port,endpoint in forwarded if port==a]
                for endpoint in routes:
                    await disconnect(a,endpoint)
                await require_disposable(a)
                if reboot:
                    await adb(a,"reboot")
                    for _ in range(90):
                        await asyncio.sleep(2)
                        try:
                            if (await adb(a,"shell","getprop","sys.boot_completed")).strip()==b"1":
                                break
                        except RuntimeError:
                            continue
                    else:
                        raise AssertionError("Update emulator failed to restart")
                    await require_disposable(a)
                    await adb(a,"shell","input","keyevent","KEYCODE_WAKEUP")
                    await adb(a,"shell","wm","dismiss-keyguard")
                else:
                    await adb(a,"shell","am","start","-n","org.kidsphone.launcher/.Home")
                if relock:
                    await locked_foreground(b"org.kidsphone.launcher/.Home",30)
                assert await pair(a)==before and await pair(b)==before
                # Instrumentation would restart the Agent and could mask or interrupt boot cleanup.
                probe=("run-as org.kidsphone.agent sh -c '"
                       "test -f shared_prefs/install.xml && "
                       "test ! -f cache/platform-pair/agent.apk && "
                       "test ! -f cache/platform-pair/launcher.apk && "
                       "grep -q \"Update not verified\" shared_prefs/install.xml && echo ready || echo waiting'")
                for _ in range(60):
                    if (await adb(a,"shell",probe)).strip()==b"ready":
                        break
                    await asyncio.sleep(.5)
                else:
                    raise AssertionError("Staged update did not reconcile on recovery")
                for endpoint in routes:
                    await forward(a,endpoint)
                await step(a,"platformRestarted",rebooted=reboot)
            if consent_reboot:
                await require_disposable(a)
                await approve()
                await step(a,"platformExpiry")
                assert await pair(a)==before and await pair(b)==before
                assert "platformApproval" not in (await admin("read"))["devices"][devices["A"]]
                await interrupt_update(True)
            if reboot_update:
                await interrupt_update(False)
                await interrupt_update(True)
            await approve()
            await step(a,"platformInstall")
            for _ in range(90):
                await asyncio.sleep(0.5)
                try:
                    if await pair(a)==expected:
                        break
                except RuntimeError:
                    continue
            assert await pair(a)==expected and await pair(b)==before
            if relock:
                # Observe Android directly before starting a new agent process ourselves.
                for _ in range(40):
                    tasks=await adb(a,"shell","dumpsys","activity","activities")
                    if (b"mLockTaskModeState=LOCKED" in tasks and
                            any(b"org.kidsphone.launcher/.Home" in line and b"ResumedActivity" in line
                                for line in tasks.splitlines())):
                        break
                    await asyncio.sleep(.5)
                else:
                    raise AssertionError("Kiosk did not resume after replacement")
            await step(a,"platformVerified")
            records=(await admin("read"))["devices"]
            assert records[devices["A"]]["lastPlatformClaim"]["reported"]
            assert "lastPlatformClaim" not in records[devices["B"]]
            for app in apps:
                assert records[devices["A"]]["status"][app]==descriptor["version"]
                assert records[devices["B"]]["status"][app]<descriptor["version"]
            assert all("platformApproval" not in d for d in records.values())
        if os.getenv("KIDS_PHONE_TEXTING_TEST") == "1":
            # Compare the shared rule with a sibling override. B misses the entire
            # revocation window, so its previous local history must still be invalidated.
            snapshot = await admin("read")
            overrides = snapshot["children"]["B"]["overrides"]
            for item in devices.values():
                assert snapshot["devices"][item]["status"]["textingModes"] is True
            async def profile_texting(mode):
                await admin("profile", name="Young Kids", settings={"texting": mode})
            async def child_texting(mode=None):
                rules = dict(overrides) if mode is None else dict(overrides, texting=mode)
                await admin("child", name="B", profile="Young Kids", overrides=rules)
            await child_texting("approved")
            await profile_texting("receive")
            await step(a, "texting", mode="receive", history="same")
            await step(b, "texting", mode="approved", history="same")
            # A download is not an observation of the new settings.
            for port,mode in ((a,"receive"),(b,"approved")):
                await step(port, "texting", mode=mode, history="same")
            observed=(await admin("read"))["devices"]
            assert observed[devices["A"]]["status"]["agentTexting"]=="receive"
            assert observed[devices["B"]]["status"]["agentTexting"]=="approved"
            await profile_texting("off")
            await step(a, "texting", mode="off")
            await step(a, "texting", mode="off")
            assert (await admin("read"))["devices"][devices["A"]]["status"]["agentTexting"]=="off"
            await step(b, "texting", mode="approved", history="same")
            await child_texting()
            snapshot = await admin("read")
            assert all(snapshot["devices"][item]["textingMode"] == "off" for item in devices.values())
            await profile_texting("approved")
            await step(a, "texting", mode="approved", history="resume")
            await step(b, "texting", mode="approved", history="new")
        if os.getenv("KIDS_PHONE_MUSIC_TEST")=="1":
            # No third-party app or account. Exercise the actual package rule and shared Android evaluator.
            music="com.apple.android.music"
            snapshot=await admin("read")
            profile=snapshot["profiles"]["Young Kids"]
            overrides=snapshot["children"]["B"]["overrides"]
            async def music_profile(mode):
                await admin("profile",name="Young Kids",settings={
                    "apps":{**profile["apps"],music:mode},
                    "appMinutes":{**profile["appMinutes"],music:15}})
            await music_profile("allow")
            await admin("child",name="B",profile="Young Kids",overrides={
                **overrides,"apps":{**overrides.get("apps",{}),music:"allow"},
                "appMinutes":{**overrides["appMinutes"],music:7}})
            await step(a,"music",mode="allow",limit=15)
            await step(b,"music",mode="allow",limit=7)
            await music_profile("block")
            await step(a,"music",mode="block",limit=15)
            await step(b,"music",mode="allow",limit=7)
            await admin("child",name="B",profile="Young Kids",overrides=overrides)
            await step(b,"music",mode="block",limit=15)
        # Keep the sibling's override, app cap, zone and message approvals through the switch.
        siblings = os.getenv("KIDS_PHONE_SIBLING_TEST") == "1"
        if siblings:
            await admin("child",name="C",profile="Young Kids")
        await admin("profile",name="Holiday",source="Young Kids",settings={"weekend":135})
        revision=(await admin("read"))["revision"]
        await admin("switch_arm",child="B",target="Holiday",expectedId="",expectedRevision=revision,
                    expectedAutomatic=False)
        rule=(await admin("read"))["children"]["B"]["switchRule"]["id"]
        for _ in range(2):
            await hass.services.async_call("kids_phone","activate_profile",{"rule":rule},blocking=True)
        snapshot=await admin("read")
        review=snapshot["children"]["B"]["switchRule"]
        assert review["state"]=="pending" and snapshot["revision"]==revision
        if siblings:
            await admin("pause_rule",child="C",expectedId="",expectedUntil=0,
                        expectedRevision=revision,package="*",minutes=5)
            await admin("switch_arm",child="A",target="Holiday",expectedId="",
                        expectedRevision=revision,expectedAutomatic=False)
            for running in (False, True):
                await admin("switch_approve",owner_denied=True,child="B",expectedId=rule,
                            expectedRevision=revision,reviewId=review["reviewId"])
                snapshot=await admin("read")
                assert snapshot["revision"]==revision
                children=snapshot["children"]
                assert children["A"]["switchRule"]["state"]=="armed"
                review=children["B"]["switchRule"]
                assert review["state"]=="pending"
                assert review["impact"]["pauses"]==review["impact"]["switches"]==1
                assert review["impact"]["activePauses"]==int(running)
                pause=children["C"]["pauseRule"]
                assert bool(pause["until"])==running
                if not running:
                    await hass.services.async_call("kids_phone","pause_apps",{"rule":pause["id"]},blocking=True)
        archive_password = None
        if os.getenv("KIDS_PHONE_RESTORE_TEST")=="1":
            root=Path(hass.config.config_dir)
            if os.getenv("KIDS_PHONE_CORE_BACKUP")=="encrypted":
                from restore_home import core_backup
                archive_password = secrets.token_urlsafe(32)
                await core_backup(hass, True, archive_password)
            else:
                import shutil
                await asyncio.to_thread(shutil.copyfile,root/".storage"/"kids_phone.household",root/".restore-snapshot")
        await step(b,"profileSwitch",weekend=90)
        await admin("switch_approve",child="B",expectedId=rule,expectedRevision=revision,
                    reviewId=review["reviewId"])
        assert (await admin("read"))["devices"][devices["B"]]["switchStatus"]=="pending"
        await step(b,"profileSwitch",weekend=135)
        await step(b,"sync",expected=20)
        snapshot=await admin("read")
        assert snapshot["devices"][devices["B"]]["switchStatus"]=="reported"
        assert snapshot["children"]["A"]["profile"]=="Young Kids"
        if siblings:
            assert snapshot["children"]["A"]["switchRule"]["state"]=="stale"
            assert snapshot["children"]["C"]["pauseRule"]["stale"]
        await admin("revoke", device=devices["A"])
        await step(a, "revoked")
        await step(b, "sync", expected=20)
        if archive_password:
            from restore_home import extract_core_backup
            await core_backup(hass, False, archive_password)
            await asyncio.to_thread(extract_core_backup, root, archive_password)
    finally:
        # A restarted emulator can lose its reverse mappings. Continue cleanup
        # on the other emulator and preserve the original test failure.
        earlier=sys.exc_info()[0]
        cleanup_failed=False
        for port,endpoint in forwarded:
            try:
                routes=await adb(port,"reverse","--list")
                if any(line.split()[-2:]==[endpoint.encode(),target.encode()]
                       for line in routes.splitlines()):
                    await adb(port,"reverse","--remove",endpoint)
            except (RuntimeError,asyncio.TimeoutError):
                cleanup_failed=True
        if cleanup_failed and earlier is None:
            raise RuntimeError("Could not release disposable emulator routes")
