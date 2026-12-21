"""Owner recovery in isolated mobile Chromium. No screenshots, traces or external origins."""
import asyncio
import json
import multiprocessing
import os
from pathlib import Path
import secrets
import tempfile
import subprocess
import sys
from urllib.parse import urlsplit

os.environ["AIOHTTP_NOSENDFILE"] = "1"

from playwright.async_api import async_playwright
from live_home import COMPONENT, ROOT, ZipFile, instance, integration, io
from restore_home import worker


def prepare(root):
    storage = root / ".storage"
    storage.mkdir()
    (storage / "onboarding").write_text(json.dumps(dict(
        version=4, minor_version=1, key="onboarding",
        data={"done": ["user", "core_config", "analytics", "integration"]})))
    _, archive = integration(ROOT)
    if "KIDS_PHONE_ZIP" in os.environ:
        assert Path(os.environ["KIDS_PHONE_ZIP"]).read_bytes() == archive
    with ZipFile(io.BytesIO(archive)) as bundle:
        bundle.extractall(root / COMPONENT)

    # Use the same real QR enrollments and saved approvals as the restart rehearsal.
    ctx = multiprocessing.get_context("spawn")
    parent, child = ctx.Pipe()
    process = ctx.Process(target=worker, args=(child, root, "snapshot"))
    process.start()
    child.close()
    try:
        with parent:
            parent.send({"keys": {secrets.token_hex(16): secrets.token_hex(32) for _ in range(2)}, "rules": {}})
            if not parent.poll(120):
                raise TimeoutError("Backup preparation timed out")
            fixture = parent.recv()
    finally:
        process.join(15)
        if process.is_alive():
            process.terminate()
            process.join()
    assert process.exitcode == 0
    (root / "kids_phone_restore").touch()
    return fixture


async def exercise(root, fixture):
    async with instance(root, claim=False) as (hass, call, ca, port):
        provider = hass.auth.get_auth_provider("homeassistant", None)
        await provider.async_initialize()
        password = secrets.token_urlsafe(32)
        await provider.async_add_auth("parent", password)
        credentials = await provider.async_get_or_create_credentials({"username": "parent"})
        owner = next(u for u in await hass.auth.async_get_users() if u.is_owner)
        await hass.auth.async_link_user(owner, credentials)
        origin = f"https://127.0.0.1:{port}"
        first, second = fixture["keys"]
        newer = fixture["revision"] + 5
        async with async_playwright() as pw:
            browser = await pw.chromium.launch(executable_path=os.getenv("PLAYWRIGHT_CHROMIUM") or None)
            stage = "login"
            try:
                context = await browser.new_context(ignore_https_errors=True, service_workers="block",
                                                    viewport={"width": 375, "height": 812})
                async def local_only(route):
                    url = urlsplit(route.request.url)
                    if url.scheme == "https" and url.netloc == urlsplit(origin).netloc:
                        await route.continue_()
                    else:
                        await route.abort()

                async def phone(device, revision=newer, **body):
                    headers = {"X-Device": device, "X-Device-Proof": fixture["keys"][device]}
                    response = await context.request.post(origin + "/api/kids_phone/sync", headers=headers,
                        data={"status": {"revision": revision}, **body}, max_redirects=0)
                    assert response.ok
                    return await response.json()

                await context.route("**/*", local_only)
                page = await context.new_page()
                page.set_default_timeout(15000)
                await page.goto(origin + "/kids-phone")
                await page.locator('input[name="username"]').fill("parent")
                await page.locator('input[name="password"]').fill(password)
                await page.locator('input[name="password"]').press("Enter")

                stage = "review hold"
                main = page.locator("kids-phone-panel main")
                await main.get_by_text("Review restored household", exact=True).wait_for()
                await main.get_by_text("Weekday minutes · 26", exact=True).wait_for()
                await main.get_by_text(next(iter(fixture["periods"])), exact=True).wait_for()
                await main.get_by_text("Young Kids", exact=True).click()
                await main.get_by_text("Weekday minutes · 60", exact=True).wait_for()
                assert await main.evaluate("e=>e.scrollWidth<=e.clientWidth")
                refresh = main.get_by_role("button", name="Refresh status", exact=True)
                resume = main.get_by_role("button", name="Resume household", exact=True)
                assert not await resume.count()
                assert await phone(first) == {"restoreHold": True}
                await asyncio.to_thread((root / "kids_phone_restore").rename, root.parent / "used-marker")
                await refresh.click()
                stage = "owner approval"
                await resume.click()
                assert (await call("read"))["restoreHold"]["marker"] is False
                await main.get_by_label("I reviewed the restored settings and contacts").check()
                page.once("dialog", lambda dialog: dialog.accept())
                await resume.click()
                await main.get_by_text("Phones awaiting restore", exact=True).wait_for()
                assert await phone(first) == {"restoreHold": True}
                code = (await phone(first, restoreCode=True))["confirmation"]
                await refresh.click()
                stage = "wrong restore code"
                entry = main.get_by_label("Restore code", exact=True)
                confirm = main.get_by_role("button", name="Confirm restored phone", exact=True)
                assert await entry.get_attribute("type") == "password"
                assert await entry.get_attribute("autocomplete") == "off"
                assert await main.evaluate("e=>e.scrollWidth<=e.clientWidth")
                await entry.fill(("0" if code[0] != "0" else "1") + code[1:])
                page.once("dialog", lambda dialog: dialog.accept())
                await confirm.click()
                await main.get_by_text("Code did not match. Attempts left · 2", exact=True).wait_for()
                assert not await entry.input_value()
                assert await phone(first) == {"restoreHold": True}
                stage = "confirm one phone"
                await entry.fill(code.upper())
                page.once("dialog", lambda dialog: dialog.accept())
                await confirm.click()
                await main.get_by_text("Restored phone confirmed.", exact=False).wait_for()
                assert not await entry.count()
                policy = (await phone(first))["policy"]
                assert policy["revision"] > newer and policy["weekday"] == 26
                assert policy["approvalPeriods"].keys() == fixture["periods"].keys()
                assert policy["approvalPeriods"] != fixture["periods"]
                assert (await phone(first, policy["revision"]))["policy"] == policy
                assert await phone(second) == {"restoreHold": True}
                stage = "phone report"
                await refresh.click()
                await main.get_by_text("Agent report · recent", exact=False).wait_for()
                await main.get_by_text("Waiting for a fresh code from this phone.", exact=True).wait_for()
                data = await call("read")
                assert set(data["restorePhones"]) == {second} and set(data["devices"]) == {first}
                assert data["devices"][first]["status"]["revision"] == policy["revision"]
                stage = "discard old registration"
                discard = main.get_by_role("button", name="Discard restored registration", exact=True)
                page.once("dialog", lambda dialog: dialog.accept())
                await discard.click()
                await discard.wait_for(state="detached")
                assert "restorePhones" not in await call("read")
                assert (await phone(first, policy["revision"]))["policy"] == policy
                print("PASS mobile restore hold, owner review, wrong code, single-phone reconnection and report")
            except Exception as err:
                print("Browser restore failed", stage, type(err).__name__, err.__traceback__.tb_lineno, flush=True)
                raise RuntimeError("Restore panel failed") from None
            finally:
                await browser.close()


if __name__ == "__main__":
    if len(sys.argv) == 1:
        # Clean up outside Home Assistant's event loop and blocking I/O detector.
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run([sys.executable, __file__, tmp], check=True, timeout=180)
    else:
        root = Path(sys.argv[1]) / "isolated"
        root.mkdir()
        asyncio.run(exercise(root, prepare(root)))
