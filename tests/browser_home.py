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
                    stage="create child"
                    await page.get_by_label("Display name").fill("Demo")
                    await page.get_by_role("button",name="Add child",exact=True).click()
                    await page.get_by_text("Demo · Young Kids",exact=True).wait_for()
                    assert "Demo" in (await call("read"))["children"]
                    stage="child override"
                    await page.get_by_label("Offline parent minutes").first.fill("8")
                    await page.get_by_role("button",name="Save child").click()
                    await page.get_by_label("Offline parent minutes").first.wait_for()
                    for _ in range(30):
                        if (await call("read"))["children"]["Demo"]["overrides"].get("offlineMinutes")==8:
                            break
                        await asyncio.sleep(.1)
                    else: raise AssertionError
                    stage="extra time settings"
                    await page.locator("summary").filter(has_text="Young Kids ·").first.click()
                    await page.get_by_label("Maximum extra minutes").first.fill("12")
                    page.once("dialog",lambda dialog: dialog.accept())
                    await page.get_by_role("button",name="Review changes").first.click()
                    for _ in range(50):
                        rule=(await call("read"))["profiles"]["Young Kids"]["requests"]["time"]
                        if rule["minutes"]==12 and rule["enabled"]:
                            break
                        await asyncio.sleep(.1)
                    else: raise AssertionError
                    await page.get_by_text("Saved in Home Assistant.",exact=False).wait_for()
                    stage="mobile pairing"
                    await page.set_viewport_size({"width":375,"height":812})
                    # Keep the generated ticket in memory. Android independently exercises QR decoding.
                    import segno
                    from unittest.mock import patch
                    make=segno.make
                    tickets=[]
                    def generate(payload,*args,**kwargs):
                        if isinstance(payload,str) and '"ticket"' in payload:
                            tickets.append(json.loads(payload)["ticket"])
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
                    await page.get_by_role("button",name="Refresh status").click()
                    field=page.get_by_label("Confirmation code",exact=True)
                    submit=page.get_by_role("button",name="Confirm phone")
                    await field.fill("short")
                    await submit.click()
                    await page.get_by_text("No attempt was used.",exact=False).wait_for()
                    await field.fill(("1" if code[0]=="0" else "0")+code[1:])
                    await submit.click()
                    await page.get_by_text("Two attempts left.",exact=False).wait_for()
                    assert await field.input_value()==""
                    assert not await page.get_by_text("Saved in Home Assistant.",exact=False).count()
                    assert (await phone({}))=={"pending":True}
                    await field.fill(code.upper())
                    await submit.click()
                    await page.get_by_text("Phone confirmed.",exact=False).wait_for()
                    stage="mobile platform approval"
                    report={"status":{"agent":1,"launcher":1}}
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
