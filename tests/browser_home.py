"""Run the real packaged panel in an isolated Chromium context. No traces or screenshots."""
import asyncio
import json
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile
from urllib.parse import urlsplit

# Chromium can cancel static asset requests during login navigation. Avoid the
# asyncio TLS sendfile fallback restoring a protocol on a closed test socket.
os.environ["AIOHTTP_NOSENDFILE"]="1"

from playwright.async_api import async_playwright
from live_home import instance, integration, ROOT, ZipFile, io


async def exercise(root):
    # A disposable, already-onboarded Home Assistant installation, without any logins.
    storage=root/".storage"
    storage.mkdir()
    (storage/"onboarding").write_text(json.dumps(dict(
        version=4,minor_version=1,key="onboarding",
        data={"done":["user","core_config","analytics","integration"]})))
    _,archive=integration(ROOT)
    if os.environ.get("KIDS_PHONE_ZIP"):
        checked=Path(os.environ["KIDS_PHONE_ZIP"]).read_bytes()
        if checked!=archive: raise ValueError("Unexpected integration archive")
        archive=checked
    with ZipFile(io.BytesIO(archive)) as bundle:
        bundle.extractall(root/"custom_components"/"kids_phone")
    async with instance(root,claim=False) as (hass,call,ca,port):
        provider=hass.auth.get_auth_provider("homeassistant",None)
        await provider.async_initialize()
        name="parent"
        password=secrets.token_urlsafe(32)
        await provider.async_add_auth(name,password)
        credentials=await provider.async_get_or_create_credentials({"username":name})
        owner=next(u for u in await hass.auth.async_get_users() if u.is_owner)
        await hass.auth.async_link_user(owner,credentials)
        async with async_playwright() as pw:
            browser=await pw.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_CHROMIUM") or None)
            try:
                context=await browser.new_context(ignore_https_errors=True,service_workers="block")
                origin=f"https://127.0.0.1:{port}"
                async def local_only(route):
                    if urlsplit(route.request.url).netloc==urlsplit(origin).netloc:
                        await route.continue_()
                    else:
                        await route.abort()
                await context.route("**/*",local_only)
                page=await context.new_page()
                page.set_default_timeout(15000)
                stage="login"
                try:
                    await page.goto(origin+"/kids-phone")
                    await page.locator('input[name="username"]').fill(name)
                    await page.locator('input[type="password"]').fill(password)
                    await page.locator('input[type="password"]').press("Enter")
                    stage="first parent"
                    await page.get_by_role("button",name="Designate me as first parent").click()
                    if os.getenv("KIDS_PHONE_IMPORT_TEST")=="1":
                        stage="review hosted backup"
                        source=await asyncio.create_subprocess_exec(sys.executable,str(Path(__file__).with_name("migrate_home.py")),
                            "fixture",stdout=asyncio.subprocess.PIPE)
                        output,_=await source.communicate()
                        assert source.returncode==0
                        payload=json.loads(output)
                        await page.set_viewport_size({"width":375,"height":812})
                        await page.get_by_text("Import a hosted family backup",exact=True).click()
                        await page.locator('input[type=file]').first.set_input_files(dict(
                            name="family.backup",mimeType="application/octet-stream",buffer=payload["archive"].encode()))
                        phrase=page.get_by_label("Backup passphrase",exact=True)
                        await phrase.fill(payload["phrase"])
                        await page.get_by_role("button",name="Review backup").click()
                        await page.get_by_text("Weekly app breaks across children · 1",exact=True).wait_for()
                        await page.get_by_text("Your hosted Parents group",exact=False).wait_for()
                        assert not (await call("read"))["children"]
                        stage="confirm import"
                        await page.get_by_role("button",name="Import family settings").click()
                        await page.get_by_role("heading",name="Connect Demo’s phone").wait_for()
                        assert (await call("read"))["studio"]["assignments"]["Demo"]
                        assert not await phrase.count()
                        print("PASS owner reviewed and imported a hosted backup on mobile",flush=True)
                        stage="export back to hosted"
                        await page.get_by_role("button",name="Advanced settings",exact=True).click()
                        password=secrets.token_urlsafe(24)
                        export_phrase=page.get_by_label("New backup passphrase")
                        repeat=page.get_by_label("Confirm backup passphrase")
                        await export_phrase.fill(password)
                        await repeat.fill("mismatch")
                        export=page.get_by_role("button",name="Download encrypted family backup")
                        await export.click()
                        await page.get_by_text("The passphrases don’t match.",exact=True).wait_for()
                        await repeat.fill(password)
                        async with page.expect_download() as download:
                            await export.click()
                        backup=await download.value
                        assert backup.suggested_filename=="family.kpf"
                        assert not await export_phrase.input_value() and not await repeat.input_value()
                        archive=await asyncio.to_thread((await backup.path()).read_text)
                        worker=await asyncio.create_subprocess_exec(sys.executable,str(Path(__file__).with_name("migrate_home.py")),
                            "verify-return",stdin=asyncio.subprocess.PIPE)
                        await worker.communicate(json.dumps(dict(archive=archive,phrase=password)).encode())
                        assert worker.returncode==0
                        stage="unsupported restriction"
                        saved=await call("read")
                        await call("child",name="Demo",profile="Young Kids",expectedRevision=saved["revision"],
                                   overrides={"staleMinutes":3})
                        await page.get_by_role("button",name="Refresh status",exact=True).click()
                        await page.get_by_label("New backup passphrase").fill(password)
                        await repeat.fill(password)
                        await export.click()
                        await page.get_by_text("Hosted management cannot preserve report timing.",exact=False).wait_for()
                        print("PASS unsupported report timing prevented export",flush=True)
                        return
                    stage="designate a second parent"
                    await page.get_by_role("button",name="Parents",exact=True).click()
                    guest=next(u for u in await hass.auth.async_get_users() if u.name=="Test Guest")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Make Test Guest a full parent",exact=True).click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    household=await call("read")
                    assert set(household["permissions"][guest.id])==set(household["rights"])
                    await call("permissions",user=guest.id,rights=[])
                    await page.get_by_role("button",name="Refresh status",exact=True).click()
                    print("PASS full parent by active Home Assistant account name",flush=True)
                    stage="create child"
                    await page.get_by_role("heading",name="Who’s getting a phone?").wait_for()
                    assert not await page.get_by_text("Parent permissions",exact=True).is_visible()
                    await page.get_by_label("Display name").fill("Demo")
                    await page.get_by_role("button",name="Add child",exact=True).click()
                    await page.get_by_role("heading",name="Connect Demo’s phone").wait_for()
                    await page.get_by_role("button",name="Advanced settings",exact=True).click()
                    await page.get_by_text("Demo · Young Kids",exact=True).wait_for()
                    assert "Demo" in (await call("read"))["children"]
                    if os.getenv("KIDS_PHONE_STUDIO_TEST")=="1":
                        stage="phone policies"
                        await page.set_viewport_size({"width":375,"height":812})
                        await page.locator('[data-page="studio"]').click()
                        studio=page.locator(".studio:visible")
                        def button(name):
                            return studio.get_by_role("button",name=name,exact=True)
                        await button("Schedules").click()
                        await button("Use School").click()
                        await button("Save period").click()
                        await studio.get_by_text("School · Priority 10",exact=True).wait_for()
                        stage="required apps"
                        await button("Apps").click()
                        await button("New Required policy").click()
                        await studio.get_by_label("Policy name").fill("Music kit")
                        await studio.get_by_label("Search apps or paste a Play link").fill("Apple Music")
                        await button("Add").click()
                        await button("Save policy").click()
                        await studio.get_by_text("Music kit",exact=True).wait_for()
                        stage="child assignments"
                        await button("Everyday & overrides").click()
                        await button("Assign policies").click()
                        dialog=studio.locator("dialog")
                        await dialog.get_by_label("Required",exact=True).select_option(label="Music kit")
                        await dialog.get_by_label("Messages",exact=True).select_option(label="Receive only")
                        await button("School").click()
                        await dialog.get_by_label("Use School").check()
                        await dialog.get_by_label("Messages",exact=True).select_option(label="Off")
                        assert await dialog.evaluate("(e)=>e.scrollWidth<=e.clientWidth+1")
                        await button("Save assignments").click()
                        await studio.get_by_text("Overrides · School",exact=True).wait_for()
                        assert await studio.evaluate("(e)=>e.scrollWidth<=e.clientWidth+1")
                        plan=(await call("read"))["studio"]
                        rows=plan["assignments"]["Demo"]
                        school,=plan["periods"]
                        assert rows[school]=={"messages":"2"} and rows["everyday"]["messages"]=="1"
                        assert plan["policies"]["required"][rows["everyday"]["required"]]["value"]==["com.apple.android.music"]
                        print("PASS mobile HA shared period, app selection and child overrides",flush=True)
                        return
                    stage="child override"
                    await page.get_by_label("Offline parent minutes").first.fill("8")
                    await page.get_by_role("button",name="Save child").click()
                    await page.get_by_label("Offline parent minutes").first.wait_for()
                    for _ in range(30):
                        if (await call("read"))["children"]["Demo"]["overrides"].get("offlineMinutes")==8:
                            break
                        await asyncio.sleep(.1)
                    else: raise AssertionError
                    await page.locator("summary").filter(has_text="Young Kids ·").first.click()
                    for label in ("Weekday minutes","Maximum extra minutes","Daily app limits","Screen time & apps","Automation reward","Extra time requests"):
                        assert not await page.get_by_text(label,exact=False).count()
                    stage="profile schedule"
                    await page.set_viewport_size({"width":375,"height":812})
                    profile=page.locator("section").filter(has=page.locator("summary").filter(has_text="Young Kids ·"))
                    package="org.demo.reader"
                    await profile.get_by_text("Apps in kids mode",exact=True).click()
                    music="com.apple.android.music"
                    music_notice="Kids Phone cannot filter explicit songs or verify Apple Music content settings."
                    music_access=profile.get_by_role("combobox",name="Apple Music access",exact=True)
                    assert await music_access.input_value()==""
                    await music_access.select_option("hide")
                    await profile.get_by_text(music_notice,exact=False).wait_for()
                    await profile.get_by_label("Android package name").fill(package)
                    await profile.get_by_role("button",name="Add app",exact=True).click()
                    await profile.get_by_label(package).select_option("ask")
                    allowed_package="org.example.reader"
                    await profile.get_by_label("Android package name").fill(allowed_package)
                    await profile.get_by_role("button",name="Add app",exact=True).click()
                    await profile.get_by_label(allowed_package).select_option("allow")
                    install_package="org.example.book"
                    await profile.get_by_label("Android package name").fill(install_package)
                    await profile.get_by_role("button",name="Add app",exact=True).click()
                    await profile.get_by_label(install_package).select_option("install")
                    await profile.get_by_label("Allow installation requests").select_option("yes")
                    await profile.get_by_label("Maximum handoff minutes").fill("12")
                    await profile.get_by_label("Allow app requests").select_option("yes")
                    await profile.get_by_label("Maximum app minutes").fill("13")
                    await profile.get_by_label("Allow contact requests").select_option("yes")
                    await profile.get_by_label("Maximum contact minutes").fill("11")
                    await profile.get_by_label("Allow schedule requests").select_option("yes")
                    await profile.get_by_label("Maximum exception minutes").fill("14")
                    await profile.get_by_label("Schedule request expires after minutes").fill("20")
                    await profile.get_by_label("Wait after declining a schedule request (minutes)").fill("22")
                    await profile.get_by_text("Weekly breaks · 0",exact=True).click()
                    await profile.get_by_role("button",name="Add break").click()
                    await profile.get_by_label("Break ends").fill("16:30")
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Review changes").first.click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    stage="child schedule replacement"
                    expected={"days":[1,2,3,4,5],"start":"16:00","end":"16:30"}
                    for _ in range(50):
                        saved=(await call("read"))["profiles"]["Young Kids"]
                        if saved["breaks"]==[expected]:
                            break
                        await asyncio.sleep(.1)
                    assert saved["breaks"]==[expected]
                    assert not saved["appMinutes"]
                    assert saved["apps"][music]=="hide"
                    assert saved["apps"][package]=="ask"
                    assert saved["apps"][allowed_package]=="allow"
                    assert saved["apps"][install_package]=="install"
                    install_rule=saved["requests"]["install"]
                    assert install_rule["enabled"] and install_rule["minutes"]==12 and not install_rule["permanent"]
                    app_rule=saved["requests"]["app"]
                    assert app_rule["enabled"] and app_rule["minutes"]==13 and not app_rule["permanent"]
                    contact_rule=saved["requests"]["contact"]
                    assert contact_rule["enabled"] and contact_rule["minutes"]==11 and not contact_rule["permanent"]
                    assert saved["requests"]["schedule"]==dict(enabled=True,minutes=14,expires=20,cooldown=22,permanent=False)
                    child=page.locator("section").filter(has_text="Demo · Young Kids")
                    await child.get_by_text("Weekly breaks · Follow profile · 1",exact=True).click()
                    await child.get_by_text("App overrides",exact=True).click()
                    child_access=child.get_by_role("combobox",name="Apple Music access",exact=True)
                    assert await child_access.input_value()==""
                    await child_access.select_option("allow")
                    await child.get_by_text(music_notice,exact=False).wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await child.get_by_label("Break schedule").select_option("replace")
                    await child.get_by_label("Break ends").fill("17:00")
                    await child.get_by_label("Installation requests").select_option("no")
                    await child.get_by_label("App requests").select_option("no")
                    await child.get_by_label("Contact requests").select_option("no")
                    await child.get_by_label("Schedule requests").select_option("no")
                    await child.get_by_role("button",name="Save child").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    edited=await call("read")
                    assert edited["children"]["Demo"]["overrides"]["breaks"]==[dict(expected,end="17:00")]
                    assert edited["profiles"]["Young Kids"]["breaks"]==[expected]
                    assert not edited["profiles"]["Young Kids"]["appMinutes"]
                    assert edited["profiles"]["Young Kids"]["apps"][music]=="hide"
                    assert "appMinutes" not in edited["children"]["Demo"]["overrides"]
                    assert edited["children"]["Demo"]["overrides"]["apps"]=={music:"allow"}
                    await child.get_by_text("App overrides",exact=True).click()
                    assert await child_access.input_value()=="allow"
                    await child_access.select_option("")
                    assert edited["children"]["Demo"]["overrides"]["requests"]["schedule"]["enabled"] is False
                    assert edited["children"]["Demo"]["overrides"]["requests"]["install"]["enabled"] is False
                    assert edited["children"]["Demo"]["overrides"]["requests"]["app"]["enabled"] is False
                    assert edited["children"]["Demo"]["overrides"]["requests"]["contact"]["enabled"] is False
                    await child.get_by_label("Installation requests").select_option("")
                    await child.get_by_label("App requests").select_option("")
                    await child.get_by_label("Contact requests").select_option("")
                    await child.get_by_label("Schedule requests").select_option("")
                    await child.get_by_text("Weekly breaks · 1",exact=True).click()
                    await child.get_by_label("Break schedule").select_option("inherit")
                    await child.get_by_role("button",name="Save child").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    overrides=(await call("read"))["children"]["Demo"]["overrides"]
                    assert "install" not in overrides.get("requests",{})
                    assert "app" not in overrides.get("requests",{})
                    assert "contact" not in overrides.get("requests",{})
                    assert "breaks" not in overrides and "schedule" not in overrides.get("requests",{})
                    assert not overrides.get("appMinutes")
                    assert music not in overrides.get("apps",{})
                    print("PASS mobile app access, child override and restored inheritance",flush=True)
                    print("PASS mobile weekly break, child replacement and inheritance",flush=True)
                    stage="bounded automation pause"
                    await child.get_by_text("Automation pause · Off",exact=True).click()
                    await child.get_by_label("Pause target").select_option(package)
                    await child.get_by_label("Pause minutes").fill("9")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await child.get_by_role("button",name="Enable automation pause").click()
                    await child.get_by_text("Automation pause · On",exact=True).click()
                    rule=(await call("read"))["children"]["Demo"]["pauseRule"]
                    assert rule["minutes"]==9 and rule["package"]==package
                    assert rule["id"] in await child.locator("code").text_content()
                    await hass.services.async_call("kids_phone","pause_apps",{"rule":rule["id"]},blocking=True)
                    await page.get_by_role("button",name="Refresh status").click()
                    await child.get_by_text("Automation pause · On",exact=True).click()
                    page.once("dialog",lambda dialog: dialog.accept())
                    await child.get_by_role("button",name="Stop current pause").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    assert not (await call("read"))["children"]["Demo"]["pauseRule"]["until"]
                    await child.get_by_text("Automation pause · On",exact=True).click()
                    page.once("dialog",lambda dialog: dialog.accept())
                    await child.get_by_role("button",name="Disable automation pause").click()
                    await child.get_by_text("Automation pause · Off",exact=True).wait_for()
                    assert not (await call("read"))["children"]["Demo"]["pauseRule"]["id"]
                    print("PASS mobile pause authorization, activation, stop and disable",flush=True)
                    stage="mobile pairing"
                    await page.set_viewport_size({"width":375,"height":812})
                    await page.get_by_role("button",name="Family overview",exact=True).click()
                    await page.get_by_role("heading",name="Connect Demo’s phone").wait_for()
                    local=page.get_by_label("Local HTTPS address",exact=True)
                    external=page.get_by_label("External HTTPS address",exact=True)
                    await page.locator("summary").filter(has_text="Connect via").first.click()
                    assert await local.input_value()==origin and await external.input_value()==origin
                    await page.get_by_text("Both fields use one shared address.",exact=False).wait_for()
                    await local.fill("http://home.example.org:8123")
                    await page.get_by_role("button",name="Pair phone",exact=True).click()
                    await page.get_by_text("Check the local HTTPS address",exact=False).wait_for()
                    await local.fill("")
                    await external.fill(origin)
                    # Keep the generated ticket in memory. Android independently exercises QR decoding.
                    import segno
                    from unittest.mock import patch
                    make=segno.make
                    tickets=[]
                    repairs=[]
                    def generate(payload,*args,**kwargs):
                        if isinstance(payload,str) and '"ticket"' in payload:
                            tickets.append(json.loads(payload)["ticket"])
                        if isinstance(payload,str) and '"repairTicket"' in payload:
                            repairs.append(json.loads(payload))
                        return make(payload,*args,**kwargs)
                    with patch.object(segno,"make",generate):
                        await page.get_by_role("button",name="Pair phone").click()
                        await page.get_by_role("img",name="Single-use pairing code",exact=False).wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    stage="confirmation"
                    device=secrets.token_hex(16)
                    headers={"X-Device":device,"X-Device-Proof":secrets.token_hex(32)}
                    async def phone(body):
                        response=await context.request.post(origin+"/api/kids_phone/sync",headers=headers,data=body)
                        assert response.ok
                        return await response.json()
                    ticket,=tickets
                    code=(await phone({"ticket":ticket}))["confirmation"]
                    assert len(code)==8 and code.isascii() and code.isdigit()
                    field=page.get_by_label("Confirmation code",exact=True)
                    submit=page.get_by_role("button",name="Confirm phone")
                    assert await field.get_attribute("inputmode")=="numeric"
                    await field.fill("abcdef12")
                    await submit.click()
                    await page.get_by_text("No attempt was used.",exact=False).wait_for()
                    await field.fill(("1" if code[0]=="0" else "0")+code[1:])
                    await submit.click()
                    await page.get_by_text("Two attempts left.",exact=False).wait_for()
                    assert await field.input_value()==""
                    assert not await page.get_by_text("Saved in Home Assistant.",exact=False).count()
                    assert (await phone({}))=={"pending":True}
                    await field.fill(code[:4]+" "+code[4:])
                    await field.press("Enter")
                    await page.get_by_text("Phone confirmed.",exact=False).wait_for()
                    await page.get_by_role("heading",name="Your family").wait_for()
                    await page.get_by_role("button",name="Phone details",exact=True).click()
                    print("PASS guided child setup, HTTPS validation, pairing, confirmation and phone details",flush=True)
                    stage="mobile texting controls"
                    approved_number="+1"+"2025550111"
                    async def refresh_family(numbers):
                        old=await page.get_by_role("button",name="Refresh status",exact=True).element_handle()
                        await call("family",numbers=numbers)
                        await old.click()
                        await old.wait_for_element_state("hidden")
                    await refresh_family([approved_number])
                    await page.get_by_text("Requested texting · Send and receive",exact=True).wait_for()
                    async def set_profile_texting(mode):
                        nonlocal stage
                        stage="open texting profile"
                        await profile.locator("summary").filter(has_text="Young Kids ·").first.click()
                        stage="choose texting mode"
                        await profile.get_by_role("combobox",name="Profile texting",exact=True).select_option(mode)
                        page.once("dialog",lambda dialog: dialog.accept())
                        stage="review texting mode"
                        await profile.get_by_role("button",name="Review changes",exact=True).click()
                    async def set_child_texting(mode):
                        await child.get_by_role("combobox",name="Child texting",exact=True).select_option(mode)
                        await child.get_by_role("button",name="Save child",exact=True).click()
                    await set_profile_texting("receive")
                    receive=page.get_by_text("Requested texting · Receive only",exact=True)
                    await receive.wait_for()
                    assert await child.get_by_role("combobox",name="Child texting",exact=True).input_value()==""
                    assert not (await phone({}))["policy"]["numbers"]
                    capable={"status":{"textingModes":True,"sms":True}}
                    readonly=(await phone(capable))["policy"]
                    assert readonly["texting"]=="receive" and readonly["numbers"]==[approved_number]
                    assert not readonly["requests"]["contact"]["enabled"]
                    await set_child_texting("off")
                    await page.get_by_text("Requested texting · Off",exact=True).wait_for()
                    closed=(await phone(capable))["policy"]
                    assert closed["texting"]=="off" and not closed["numbers"] and not closed["approvalPeriods"]
                    stage="mobile SMS permissions"
                    report=dict(revision=closed["revision"],home=False,sms=False,textingModes=True,
                                smsRead=True,smsReceive=False,smsSend=False)
                    await phone({"status":report})
                    await page.get_by_role("button",name="Refresh status",exact=True).click()
                    await page.get_by_text("Missing SMS permissions · receive.",exact=False).wait_for()
                    await page.get_by_text("Select Kids Phone as the default SMS app",exact=False).wait_for()
                    await page.get_by_text("Kids Phone is not the default launcher.",exact=False).wait_for()
                    report.update(home=True,sms=True,smsReceive=True)
                    await phone({"status":report})
                    await page.get_by_role("button",name="Refresh status",exact=True).click()
                    await page.get_by_text("Phone reports SMS permissions for read, receive.",exact=False).wait_for()
                    assert not await page.get_by_text("Missing SMS permissions",exact=False).count()
                    print("PASS mobile Home and SMS role loss, permission warning and recovery",flush=True)
                    assert await page.locator("kids-phone-panel main").evaluate("e=>e.scrollWidth<=e.clientWidth")
                    await set_child_texting("")
                    await receive.wait_for()
                    resumed=(await phone(capable))["policy"]
                    assert resumed["texting"]=="receive" and resumed["numbers"]==[approved_number]
                    assert resumed["approvalPeriods"]!=readonly["approvalPeriods"]
                    await set_profile_texting("approved")
                    await page.get_by_text("Requested texting · Send and receive",exact=True).wait_for()
                    assert (await phone(capable))["policy"]["requests"]["contact"]["enabled"]
                    await refresh_family([])
                    print("PASS mobile texting controls, compatibility, fresh approvals and inheritance",flush=True)
                    stage="mobile credential repair"
                    revision=(await call("read"))["revision"]
                    inherited=(await phone({}))["policy"]
                    assert inherited["revision"]==revision
                    assert inherited["apps"][music]=="hide" and not inherited.get("appMinutes")
                    print("PASS mobile Apple Music profile, child override, inheritance and policy delivery",flush=True)
                    repair=page.get_by_text("Repair phone credential",exact=True)
                    await repair.click()
                    qr=page.get_by_role("img",name="Single-use repair code",exact=False)
                    with patch.object(segno,"make",generate):
                        page.once("dialog",lambda dialog: dialog.accept())
                        await page.get_by_role("button",name="Create repair QR").click()
                        await qr.wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    payload,=repairs
                    assert set(payload)=={"device","repairTicket"} and payload["device"]==device
                    candidate={**headers,"X-Device-Proof":secrets.token_hex(32)}
                    sync=origin+"/api/kids_phone/sync"
                    exchange=await context.request.post(sync,headers=candidate,
                        data={"repairTicket":payload["repairTicket"],"status":{"revision":revision}})
                    assert exchange.ok
                    challenge=await exchange.json()
                    assert set(challenge)=={"repairPending","confirmation"} and challenge["repairPending"] is True
                    code=challenge["confirmation"]
                    await page.get_by_role("button",name="Refresh status").click()
                    await qr.wait_for(state="detached")
                    await repair.click()
                    field=page.get_by_label("Repair code",exact=True)
                    submit=page.get_by_role("button",name="Confirm repair",exact=True)
                    assert await field.get_attribute("type")=="password"
                    await field.fill(("1" if code[0]=="0" else "0")+code[1:])
                    page.once("dialog",lambda dialog: dialog.accept())
                    await submit.click()
                    await page.get_by_text("Code did not match. Attempts left · 2",exact=True).wait_for()
                    assert await field.input_value()==""
                    assert (await context.request.post(sync,headers=candidate,data={})).status==403
                    assert (await phone({}))["policy"]["revision"]==revision
                    await field.fill(code.upper())
                    page.once("dialog",lambda dialog: dialog.accept())
                    await submit.click()
                    await page.get_by_text("Phone credential replaced. Sync twice",exact=False).wait_for()
                    assert (await context.request.post(sync,headers=headers,data={})).status==403
                    headers=candidate
                    assert await phone({"repairProbe":True})=={"repairReady":True}
                    assert (await phone({}))["policy"]["revision"]==revision
                    print("PASS mobile owner repair, rejected code, credential replacement and old proof denial",flush=True)
                    stage="network settings report"
                    fresh={"timeReward":True,"owner":True,"dns":True,"vpn":False,"vpnConfigured":False,
                           "networkJournal":True,"revision":revision}
                    await phone({"status":fresh})
                    await page.get_by_role("button",name="Refresh status").click()
                    await page.get_by_text("No managed VPN requested · Always-on VPN configured no",exact=False).wait_for()
                    stage="mobile app drift"
                    failed=dict(fresh,managed=True,parent=False,apps={allowed_package:"failed"})
                    await phone({"status":failed})
                    notice=page.get_by_text("Phone reports or policy changed.",exact=False).first
                    await notice.wait_for()
                    drift=page.get_by_text("App controls need attention",exact=False)
                    await drift.wait_for()
                    await page.get_by_role("button",name="Refresh status").click()
                    await drift.wait_for()
                    assert not await notice.is_visible()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    stage="mobile kiosk allowlist evidence"
                    observed=dict(failed,home=True,usage=True,kiosk=False,lockInterrupted=False,systemGuard=True,activityGuard=True,
                                  apps={allowed_package:"allowed"})
                    for locked in (False, True):
                        await phone({"status":dict(observed,kiosk=locked)})
                        expected="Phone reported a locked kiosk" if locked else "Kiosk enforcement unverified"
                        await page.get_by_text(expected,exact=False).wait_for(state="attached")
                        summary=page.locator("summary").filter(has_text="Configured apps").first
                        if not await summary.evaluate("e=>e.parentElement.open"):
                            await summary.click()
                        await page.get_by_text("Last observation · On kiosk allowlist",exact=False).first.wait_for()
                        assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    print("PASS mobile allowlist and separate kiosk lock evidence",flush=True)
                    await phone({"status":dict(failed,revision=revision-1)})
                    await page.get_by_text("Network settings unverified.",exact=False).wait_for()
                    assert not await page.get_by_text("Phone reported a locked kiosk",exact=False).count()
                    assert await summary.evaluate("e=>e.parentElement.open")
                    print("PASS automatic kiosk, network and app evidence withdrawal without closing details",flush=True)
                    assert not await drift.count()
                    assert not await page.get_by_text("Last observation · Change failed",exact=False).count()
                    await phone({"status":fresh})
                    await page.get_by_role("button",name="Refresh status").click()
                    await page.get_by_text("No managed VPN requested · Always-on VPN configured no",exact=False).wait_for()
                    print("PASS mobile app control warning and old revision suppression",flush=True)
                    stage="network settings report"
                    conflict=page.get_by_text("The saved network setup no longer matches.",exact=False)
                    await phone({"status":dict(fresh,networkSetupMatches=False)})
                    await page.get_by_role("button",name="Refresh status").click()
                    await conflict.wait_for()
                    await phone({"status":dict(fresh,dns=False)})
                    await page.get_by_role("button",name="Refresh status").click()
                    await page.get_by_text("Network settings need attention.",exact=False).wait_for()
                    assert not await conflict.count()
                    await phone({"status":dict(fresh,networkSetupMatches=False,revision=revision-1)})
                    await page.get_by_role("button",name="Refresh status").click()
                    await page.get_by_text("Network settings unverified.",exact=False).wait_for()
                    assert not await conflict.count()
                    assert not await page.get_by_text("Private DNS and settings restrictions matched",exact=False).count()
                    print("PASS network drift and stale revision reporting",flush=True)
                    stage="mobile platform approval"
                    report={"status":{"agent":1,"launcher":1,"pairedUpdates":True}}
                    assert "policy" in await phone(report)
                    await page.get_by_role("button",name="Refresh status").click()
                    await page.get_by_text("Update agent and launcher together",exact=True).click()
                    selection=page.get_by_label("Paired update descriptor (JSON)")
                    item={"version":2,"agentSha256":"a"*64,"launcherSha256":"b"*64,"signer":"c"*64}
                    await selection.set_input_files({"name":"pair.json","mimeType":"application/json",
                                                     "buffer":json.dumps(item).encode()})
                    confirm=page.get_by_role("button",name="Approve paired update")
                    await confirm.wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await confirm.click()
                    await page.get_by_text("Kids Phone update · review or cancel",exact=True).click()
                    grant=(await phone(report))["platformApproval"]
                    assert all(grant[k]==v for k,v in item.items())
                    stage="mobile platform cancellation"
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Cancel paired update").click()
                    await page.get_by_text("Update agent and launcher together",exact=True).wait_for()
                    assert "platformApproval" not in await phone(report)
                    stage="mobile post-claim reports"
                    await page.get_by_text("Update agent and launcher together",exact=True).click()
                    await selection.set_input_files({"name":"pair.json","mimeType":"application/json",
                                                     "buffer":json.dumps(item).encode()})
                    page.once("dialog",lambda dialog: dialog.accept())
                    await confirm.click()
                    await page.get_by_text("Kids Phone update · review or cancel",exact=True).wait_for()
                    synced=await phone(report)
                    uid=synced["platformApproval"]["id"]
                    report["status"]["revision"]=synced["policy"]["revision"]
                    assert (await phone(dict(report,platformClaim=uid)))["platformClaimed"]==uid
                    refresh=page.get_by_role("button",name="Refresh status")
                    await refresh.click()
                    await page.get_by_text("Installation unconfirmed.",exact=False).wait_for()
                    for agent,launcher,message in ((1,1,"still report an older version"),
                                                   (2,1,"Version mismatch."),
                                                   (2,2,"Both reported codes match")):
                        await phone({"status":{"agent":agent,"launcher":launcher}})
                        await refresh.click()
                        await page.get_by_text(message,exact=False).wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    stage="mobile schedule exception"
                    async def schedule_request():
                        status=dict(report["status"],revision=(await call("read"))["revision"],
                                    scheduleBreaks=True,scheduleExceptions=True)
                        body={"request":secrets.token_hex(16),"kind":"schedule","scope":"break:0","status":status}
                        result=await phone(body)
                        assert "scheduleGrant" not in result and result["decision"]["state"]=="pending"
                        return body
                    exception=await schedule_request()
                    await refresh.click()
                    await page.get_by_text("Demo requests a schedule exception · "+device[-8:],exact=True).wait_for()
                    await page.get_by_text("Weekly break 1 · Mon, Tue, Wed, Thu, Fri · 16:00–16:30",exact=False).wait_for()
                    duration=page.get_by_label("Exception minutes",exact=True)
                    assert await duration.input_value()=="14" and await duration.get_attribute("max")=="14"
                    await duration.fill("6")
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await page.get_by_role("button",name="Approve exception").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    grant=(await phone(exception))["scheduleGrant"]
                    assert grant["id"]==exception["request"] and grant["scope"]=="break:0" and grant["minutes"]==6
                    print("PASS mobile schedule request settings, child override and scoped approval",flush=True)
                    stage="mobile temporary texting approval"
                    number="+1"+"2025550117"
                    async def contact_request():
                        status=dict(report["status"],revision=(await call("read"))["revision"],contactRequests=True)
                        body={"request":secrets.token_hex(16),"kind":"contact","number":number,"status":status}
                        result=await phone(body)
                        assert "contactGrant" not in result and result["decision"]["state"]=="pending"
                        return body
                    contact=await contact_request()
                    await refresh.click()
                    await page.get_by_text("Demo requests temporary texting · "+device[-8:],exact=True).wait_for()
                    await page.get_by_text(number,exact=True).wait_for()
                    duration=page.get_by_label("Contact minutes",exact=True)
                    assert await duration.input_value()=="11" and await duration.get_attribute("max")=="11"
                    await duration.fill("5")
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await page.get_by_role("button",name="Approve temporary texting").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    response=await phone(contact)
                    grant=response["contactGrant"]
                    assert grant["id"]==contact["request"] and grant["number"]==number and grant["minutes"]==5
                    assert number not in response["policy"]["numbers"]
                    print("PASS mobile temporary texting approval without changing permanent numbers",flush=True)
                    stage="mobile temporary app approval"
                    async def app_request():
                        status=dict(report["status"],revision=(await call("read"))["revision"],appRequests=True)
                        body={"request":secrets.token_hex(16),"kind":"app","package":package,"status":status}
                        result=await phone(body)
                        assert "appGrant" not in result and result["decision"]["state"]=="pending"
                        return body
                    app=await app_request()
                    await refresh.click()
                    heading="Demo requests temporary app access · "+device[-8:]
                    request=page.locator("section").filter(has_text=heading)
                    await request.get_by_text(package,exact=False).wait_for()
                    duration=request.get_by_label("App minutes",exact=True)
                    assert await duration.input_value()=="13" and await duration.get_attribute("max")=="13"
                    await duration.fill("7")
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await request.get_by_role("button",name="Approve temporary app access").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    response=await phone(app)
                    grant=response["appGrant"]
                    assert grant["id"]==app["request"] and grant["package"]==package and grant["minutes"]==7
                    assert response["policy"]["apps"][package]=="ask"
                    print("PASS mobile temporary app access without changing permanent app rules",flush=True)
                    stage="mobile installation handoff"
                    async def install_request():
                        status=dict(report["status"],revision=(await call("read"))["revision"],
                                    installRequests=True,apps={install_package:"missing"})
                        body={"request":secrets.token_hex(16),"kind":"install","package":install_package,"status":status}
                        result=await phone(body)
                        assert "installGrant" not in result and result["decision"]["state"]=="pending"
                        return body
                    install=await install_request()
                    await refresh.click()
                    request=page.locator("section").filter(has_text="Demo requests installation · "+device[-8:])
                    await request.get_by_text(install_package,exact=False).first.wait_for()
                    duration=request.get_by_label("Handoff minutes",exact=True)
                    assert await duration.input_value()=="12" and await duration.get_attribute("max")=="12"
                    await duration.fill("8")
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await request.get_by_role("button",name="Approve installation handoff").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    handoff=page.locator("section").filter(has_text="Demo · Installation handoff · "+device[-8:])
                    await handoff.get_by_text(install_package,exact=False).first.wait_for()
                    response=await phone(install)
                    grant=response["installGrant"]
                    assert grant["id"]==install["request"] and grant["package"]==install_package and grant["minutes"]==8
                    assert response["policy"]["apps"][install_package]=="install"
                    assert "apkApproval" not in response and "platformApproval" not in response
                    print("PASS mobile installation handoff without APK approval or launch rights",flush=True)
                    stage="mobile handoff file approval and cancellation"
                    await page.get_by_text("Approve a local APK",exact=True).click()
                    await page.get_by_label("Hidden app").select_option(install_package)
                    await page.get_by_label("Android version code").fill("42")
                    await page.get_by_label("APK file SHA-256").fill("d"*64)
                    await page.get_by_label("Signing certificate SHA-256").fill("e"*64)
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Approve APK for up to 15 minutes").click()
                    await page.get_by_text("Local APK approval · review or cancel",exact=True).click()
                    approved=await phone(install)
                    assert approved["apkApproval"]["package"]==install_package
                    assert approved["apkApproval"]["until"]==grant["until"]
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Cancel APK approval").click()
                    await page.get_by_text("Approve a local APK",exact=True).wait_for()
                    cancelled=await phone(install)
                    assert "apkApproval" not in cancelled and cancelled["installGrant"]==grant
                    print("PASS mobile handoff file approval and cancellation",flush=True)
                    stage="concurrent policy edits"
                    other=await context.new_page()
                    other.set_default_timeout(15000)
                    await other.goto(origin+"/kids-phone")
                    await other.get_by_role("button",name="Advanced settings",exact=True).click()
                    other_minutes=other.get_by_label("Offline parent minutes").first
                    await other_minutes.fill("9")
                    await page.get_by_label("Offline parent minutes").first.fill("10")
                    await page.get_by_role("button",name="Save child").click()
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    await other.get_by_role("button",name="Save child").click()
                    await other.get_by_text("Changes could not be confirmed.",exact=False).wait_for()
                    assert await other_minutes.input_value()=="9"
                    assert (await call("read"))["children"]["Demo"]["overrides"]["offlineMinutes"]==10
                    await other.get_by_role("button",name="Refresh status").click()
                    assert await other_minutes.input_value()=="10"
                    other.once("dialog",lambda dialog: dialog.accept())
                    await other.get_by_role("button",name="Reset all overrides").click()
                    await other.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    assert not (await call("read"))["children"]["Demo"]["overrides"]
                    assert await other_minutes.input_value()==""
                    await other.close()
                    await refresh.click()
                    print("PASS concurrent edit rejection, refresh and reset to inherited settings",flush=True)
                    stage="delegate unlock only"
                    helper=next(u for u in await hass.auth.async_get_users() if u.name=="Test Guest")
                    assert not helper.is_admin
                    guest_password=secrets.token_urlsafe(32)
                    await provider.async_add_auth("guardian",guest_password)
                    guest_credentials=await provider.async_get_or_create_credentials({"username":"guardian"})
                    await hass.auth.async_link_user(helper,guest_credentials)
                    await page.get_by_label("Home Assistant user ID").fill(helper.id)
                    await page.get_by_role("checkbox",name="unlock",exact=True).check()
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Apply permissions").click()
                    await page.get_by_role("button",name=helper.id,exact=True).wait_for()
                    assert (await call("read"))["permissions"][helper.id]==["unlock"]
                    async def ask():
                        body={"request":secrets.token_hex(16),"kind":"unlock","status":report["status"]}
                        assert (await phone(body))["decision"]["state"]=="pending"
                        return body
                    restricted=await schedule_request()
                    assert not {"appGrant","contactGrant","installGrant"}.intersection(await phone(report))
                    private_app=await app_request()
                    private_contact=await contact_request()
                    first=await ask()
                    private_install=await install_request()
                    stage="limited guardian login"
                    separate=await browser.new_context(ignore_https_errors=True,service_workers="block")
                    await separate.route("**/*",local_only)
                    guardian=await separate.new_page()
                    guardian.set_default_timeout(15000)
                    await guardian.goto(origin+"/kids-phone")
                    await guardian.locator('input[name="username"]').fill("guardian")
                    await guardian.locator('input[type="password"]').fill(guest_password)
                    await guardian.locator('input[type="password"]').press("Enter")
                    approve=guardian.get_by_role("button",name="Approve",exact=True)
                    await approve.wait_for()
                    for text in ("Parent permissions","Shared family contacts","Update agent and launcher together",
                                 "Pair phone","Repair phone credential","Save child","Child texting","Profile texting","Requested texting","Configured apps","Last paired approval consumed",
                                 music,"Apple Music access","Add Apple Music limit",music_notice,
                                 install_package,"requests installation","Approve installation handoff","Decline installation request",
                                 "requests temporary app access","Approve temporary app access","Decline app request",
                                 "requests a schedule exception","Approve exception","Decline exception"):
                        assert not await guardian.get_by_text(text,exact=False).count()
                    for text in (number,"requests temporary texting","Approve temporary texting","Decline contact request"):
                        assert not await guardian.get_by_text(text,exact=False).count()
                    stage="limited guardian request privacy"
                    panel=guardian.locator("kids-phone-panel")
                    assert await panel.evaluate("""async (panel,[unlock,schedule,contact,number,app,install,pkg,music])=>{
                        const data=await panel.call("read");
                        const {requests}=data;
                        return unlock in requests && !(schedule in requests) && !(contact in requests) &&
                               !(app in requests) && !(install in requests) &&
                               !JSON.stringify(data).includes(music) &&
                               !JSON.stringify(data).includes(pkg) && !JSON.stringify(data).includes(number);
                    }""",[first["request"],restricted["request"],private_contact["request"],number,
                          private_app["request"],private_install["request"],install_package,music])
                    # Verify the server rejects both decisions even when bypassing the hidden buttons.
                    for pending in (private_install,restricted,private_contact,private_app):
                        for approve_action in (True,False):
                            args={"id":pending["request"],"approve":approve_action}
                            if approve_action: args["minutes"]=1
                            denied=await panel.evaluate("""async (panel,args)=>{
                                try{
                                    await panel.h.callWS({type:"kids_phone/manage",op:"decision",args});
                                    return false;
                                }catch(error){return error.code==="access_denied"}
                            }""",args)
                            assert denied
                        assert (await phone(pending))["decision"]["state"]=="pending"
                    print("PASS unlock-only guardian cannot read or decide installation, schedule, app and contact requests",flush=True)
                    stage="limited guardian decision"
                    await guardian.get_by_label("Minutes",exact=True).fill("1")
                    await approve.click()
                    await guardian.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    decision=(await phone(first))["decision"]
                    assert decision["state"]=="approved" and decision["minutes"]==1
                    stage="withdraw guardian approval"
                    withdraw=guardian.get_by_role("button",name="Withdraw approval",exact=True)
                    guardian.once("dialog",lambda dialog: dialog.accept())
                    await withdraw.click()
                    await withdraw.wait_for(state="detached")
                    assert (await phone(first))["decision"]["state"]=="expired"
                    second=await ask()
                    refresh_guest=guardian.get_by_role("button",name="Refresh status")
                    await approve.wait_for()
                    print("PASS guardian withdrew approval and saw next request without refresh",flush=True)
                    stage="withdraw access during active session"
                    await page.get_by_role("button",name=helper.id,exact=True).click()
                    await page.get_by_role("checkbox",name="unlock",exact=True).uncheck()
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Apply permissions").click()
                    await page.get_by_label("Home Assistant user ID").wait_for()
                    for _ in range(50):
                        if not (await call("read"))["permissions"].get(helper.id):
                            break
                        await asyncio.sleep(.1)
                    else: raise AssertionError
                    # The open guardian screen must clear without a click or a refresh.
                    await guardian.get_by_text("Access denied.",exact=False).wait_for()
                    await call("decision",denied=True,id=second["request"],approve=True,minutes=1)
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    assert not await approve.count()
                    assert (await phone(second))["decision"]["state"]=="pending"
                    await refresh_guest.click()
                    await guardian.get_by_text("Access denied.",exact=False).wait_for()
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    stage="suspend guardian dashboard"
                    await call("permissions",user=helper.id,rights=["unlock"])
                    await refresh_guest.click()
                    await approve.wait_for()
                    # Simulate only the headless browser visibility transition.
                    # Guardian authorization and dashboard reads use the running server.
                    async def visibility(hidden):
                        await guardian.evaluate("""hidden=>{
                            Object.defineProperty(document,"visibilityState",{configurable:true,value:hidden?"hidden":"visible"});
                            Object.defineProperty(document,"hidden",{configurable:true,value:hidden});
                            document.dispatchEvent(new Event("visibilitychange"));
                        }""",hidden)
                    await visibility(True)
                    hidden_notice=guardian.get_by_text("Dashboard hidden. Refresh to verify access again.",exact=True)
                    await hidden_notice.wait_for()
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    assert not await approve.count()
                    await call("permissions",user=helper.id,rights=[])
                    stage="resume guardian dashboard after withdrawal"
                    await visibility(False)
                    await hidden_notice.wait_for()
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    assert not await approve.count()
                    await guardian.get_by_role("button",name="Refresh status").click()
                    await guardian.get_by_text("Access denied.",exact=False).wait_for()
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    assert not await approve.count()
                    print("PASS simulated dashboard suspension and permission withdrawal on live guardian session",flush=True)
                    stage="native zone withdrawal on the open dashboard"
                    from homeassistant.auth.const import GROUP_ID_READ_ONLY
                    zone="zone.test_school"
                    hass.states.async_set(zone,"0",dict(latitude=0,longitude=0,radius=90))
                    await hass.auth.async_update_user(helper,group_ids=[GROUP_ID_READ_ONLY])
                    await call("permissions",user=helper.id,rights=["profiles","location"])
                    await call("profile",name="Young Kids",settings={"zones":[zone],"school":{"zone":zone}})
                    await refresh_guest.click()
                    await guardian.get_by_text("Starter profiles",exact=True).wait_for()
                    assert await guardian.locator("option").filter(has_text=zone).count()
                    await hass.auth.async_update_user(helper,group_ids=[])
                    await guardian.get_by_text("Access changed.",exact=False).wait_for()
                    assert not await guardian.locator("option").filter(has_text=zone).count()
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    await refresh_guest.click()
                    await guardian.get_by_text("Starter profiles",exact=True).wait_for()
                    assert not await guardian.locator("option").filter(has_text=zone).count()
                    assert await guardian.get_by_text("Editing and pairing require",exact=False).count()
                    print("PASS native permission loss clears an open browser and reloads a redacted view",flush=True)
                    stage="deactivate guardian with dashboard open"
                    await hass.auth.async_deactivate_user(helper)
                    await guardian.get_by_text("Starter profiles",exact=True).wait_for(state="detached")
                    assert not await guardian.get_by_text("Demo",exact=False).count()
                    print("PASS account deactivation clears the active dashboard",flush=True)
                    await separate.close()
                    print("PASS restricted guardian login, approval and automatic lock after permission withdrawal",flush=True)
                    stage="mobile profile switch preview"
                    await page.reload()
                    await page.get_by_role("button",name="Add another child",exact=True).click()
                    await page.get_by_label("Display name").fill("Second, Third")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Add children",exact=True).click()
                    await page.locator("article.member").nth(2).wait_for()
                    assert {"Second","Third"}<=set((await call("read"))["children"])
                    print("PASS add siblings together from the family overview",flush=True)
                    overrides={"weekday":23,"offlineMinutes":7}
                    contacts=["+1"+"2025550119"]
                    await call("child",name="Demo",profile="Young Kids",numbers=contacts,overrides=overrides)
                    before=await call("read")
                    prior=(await phone({"status":dict(fresh,revision=before["revision"])}))["policy"]
                    assert prior["school"]["zone"]==zone and prior["weekday"]==23
                    # Native zone changes can lock the previous dashboard until it reloads.
                    await page.reload()
                    await page.get_by_role("heading",name="Your family").wait_for()
                    assert await page.locator("kids-phone-panel article.member").count()==3
                    await page.get_by_role("button",name="Advanced settings",exact=True).click()
                    await child.get_by_text("Profile automation · Off",exact=True).click()
                    await child.get_by_label("Target profile").select_option("Teens")
                    await child.get_by_role("button",name="Preview switch",exact=True).click()
                    arm=child.get_by_role("button",name="Arm switch",exact=True)
                    await arm.wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await arm.click()
                    await child.get_by_text("Profile automation · Armed",exact=True).click()
                    rule=(await call("read"))["children"]["Demo"]["switchRule"]
                    assert rule["state"]=="armed" and rule["target"]=="Teens" and not rule["automatic"]
                    assert any(rule["id"] in text for text in await child.locator("code").all_text_contents())
                    stage="mobile profile switch awaiting approval"
                    await hass.services.async_call("kids_phone","activate_profile",{"rule":rule["id"]},blocking=True)
                    pending=await call("read")
                    assert pending["revision"]==before["revision"]
                    assert pending["children"]["Demo"]["profile"]=="Young Kids"
                    assert pending["children"]["Demo"]["switchRule"]["state"]=="pending"
                    assert (await phone({"status":dict(fresh,revision=before["revision"])}))["policy"]==prior
                    await refresh.click()
                    await child.get_by_text("Profile automation · Pending approval",exact=True).click()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    stage="mobile stale profile switch after sibling pauses"
                    for sibling in ("Second","Third"):
                        await call("pause_rule",child=sibling,expectedRevision=before["revision"],
                                   expectedId="",expectedUntil=0,package="*",minutes=5)
                    siblings=await call("read")
                    pause=siblings["children"]["Third"]["pauseRule"]["id"]
                    await hass.services.async_call("kids_phone","pause_apps",{"rule":pause},blocking=True)
                    page.once("dialog",lambda dialog: dialog.accept())
                    await child.get_by_role("button",name="Approve switch",exact=True).click()
                    await child.get_by_text("Switch declined.",exact=False).wait_for()
                    safe=await call("read")
                    assert safe["revision"]==before["revision"]
                    assert safe["children"]["Third"]["pauseRule"]["until"]>0
                    assert safe["children"]["Demo"]["profile"]=="Young Kids"
                    await refresh.click()
                    await child.get_by_text("Profile automation · Pending approval",exact=True).click()
                    await child.get_by_text("Pause rules · 2 / Running pauses · 1",exact=False).wait_for()
                    assert await page.locator("kids-phone-panel main").evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    print("PASS mobile three-child switch rejects stale review and preserves sibling pause",flush=True)
                    stage="mobile profile switch approval and delivery"
                    page.once("dialog",lambda dialog: dialog.accept())
                    await child.get_by_role("button",name="Approve switch",exact=True).click()
                    await page.get_by_text("Demo · Teens",exact=True).wait_for()
                    await page.get_by_text("Profile automation · Applied",exact=True).wait_for()
                    applied=await call("read")
                    changed=applied["children"]["Demo"]
                    assert changed["profile"]=="Teens" and changed["switchRule"]["state"]=="applied"
                    assert changed["overrides"]==overrides and changed["numbers"]==contacts
                    assert applied["revision"]==before["revision"]+1
                    assert applied["devices"][device]["switchStatus"]=="pending"
                    delivered=(await phone({"status":dict(fresh,revision=before["revision"])}))["policy"]
                    assert delivered["revision"]==applied["revision"] and delivered["school"]["zone"]==""
                    assert delivered["weekend"]==applied["profiles"]["Teens"]["weekend"]!=prior["weekend"]
                    assert delivered["weekday"]==23 and delivered["offlineMinutes"]==7
                    assert delivered["numbers"]==prior["numbers"] and contacts[0] in delivered["numbers"]
                    assert delivered["approvalPeriods"]==prior["approvalPeriods"]
                    await phone({"status":dict(fresh,revision=delivered["revision"])})
                    assert (await call("read"))["devices"][device]["switchStatus"]=="reported"
                    print("PASS mobile protected profile switch, retained overrides and contacts, delivery and receipt",flush=True)
                    stage="mobile contact reports during editing"
                    await page.get_by_role("button",name="Refresh status",exact=True).first.click()
                    await page.locator('.primaryNav [data-page="contacts"]').click()
                    reports=page.locator(".contactReports")
                    await reports.filter(has_text="reported the latest settings").wait_for()
                    await page.get_by_role("button",name="Add contact",exact=True).first.click()
                    draft=page.locator(".stage input").first
                    await draft.fill("Draft")
                    await phone({"status":dict(fresh,revision=before["revision"])})
                    await reports.filter(has_text="Still reporting earlier settings").wait_for()
                    assert await reports.evaluate("(e)=>e.scrollWidth<=e.clientWidth")
                    await phone({"status":dict(fresh,revision=delivered["revision"])})
                    await reports.filter(has_text="reported the latest settings").wait_for()
                    assert await draft.input_value()=="Draft"
                    print("PASS mobile phone reports refresh without replacing a contact draft",flush=True)
                except Exception as err:
                    print("Browser check failed",stage,type(err).__name__,err.__traceback__.tb_lineno,flush=True)
                    raise RuntimeError("Browser behavior failed") from None
                print("PASS browser login, claim, edit, pairing, rejected code, retry, mobile update approval, cancellation and width",flush=True)
            finally:
                await browser.close()


if __name__=="__main__":
    if len(sys.argv)==1:
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run([sys.executable,__file__,tmp],check=True,timeout=120)
    else:
        root=Path(sys.argv[1])
        if any(root.iterdir()): raise ValueError("Requires fresh test directory")
        asyncio.run(exercise(root))
