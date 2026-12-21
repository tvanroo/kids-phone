"""Isolated browser acceptance. Run from the repository root with PYTHONPATH=."""
import os
import secrets
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread

from playwright.sync_api import sync_playwright, expect

from hosted.preview import serve, schedule


def run(browser, server, width):
    origin = server.origin
    start = 1735689600  # Jan 1, 2025 UTC
    server.clock = lambda: start
    context = browser.new_context(viewport={"width":width,"height":850})
    page = context.new_page()
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.set_default_timeout(4000)
    def click(label):
        page.get_by_role("button",name=label,exact=True).click()
    def fits():
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")

    page.goto(origin)
    def credentials():
        page.get_by_label("Parent username").fill("demo"+str(width))
        page.get_by_label("Passphrase (15 or more").fill(phrase)
    phrase=secrets.token_urlsafe(24)
    credentials()
    click("Start free trial")
    expect(page.locator("#once")).not_to_be_empty()
    click("Done")
    page.get_by_label("First name").fill("Demo")
    click("Add child")
    expect(page.locator("#people")).to_contain_text("Young Kids")
    fits()
    click("Edit rules")
    page.get_by_label("Bedtime").fill("20:30")
    page.get_by_label("Android package").fill("org.example.reader")
    click("Save rules")
    expect(page.locator("#people")).to_contain_text("20:30")
    click("Contacts")
    page.locator('#contact input[name="name"]').fill("Example")
    page.get_by_label("International number").fill("+1"+"2025550100")
    click("Save contact")
    expect(page.locator("#book")).to_contain_text("Whole family")
    click("Subscription")
    click("Simulate annual subscription")
    click("Simulate $19.99 payment")
    expect(page.locator("#value")).to_contain_text("$19.99")
    if width == 768:
        server.clock = lambda: start + 351 * 86400
        schedule(server)
        page.reload()
        credentials()
        click("Sign in")
        click("Subscription")
        expect(page.locator("#history")).to_contain_text("14d reminder")
    elif width == 1280:
        server.clock = lambda: start + 365 * 86400
        schedule(server)
        page.reload()
        credentials()
        click("Sign in")
        click("Subscription")
        expect(page.locator("#history article")).to_have_count(3)
    click("Turn off renewal")
    expect(page.locator("#term")).to_contain_text("Renewal off")
    click("Cancel subscription")
    click("Go back")
    click("Cancel subscription")
    fits()
    click("Cancel and refund $0.77" if width == 768 else "Cancel and refund $19.99")
    expect(page.locator("#value")).to_contain_text("Simulated refund issued")
    page.reload()
    click("Subscription")
    expect(page.locator("#history")).to_contain_text("refund")
    page.get_by_label("Backup passphrase").fill(secrets.token_urlsafe(24))
    with page.expect_download() as download:
        click("Download encrypted backup")
    assert download.value.path().stat().st_size > 60 and "Example" not in download.value.path().read_text()
    click("Family")
    expect(page.locator("#people")).to_contain_text("Demo")
    expect(page.locator("#child")).to_be_hidden()
    assert page.request.post(origin+"/api",data={"op":"read"},headers={"Origin":"https://example.org"}).status == 403
    assert page.request.post(origin+"/api",data={"op":"tick"},headers={"Origin":origin}).status == 400
    assert not errors, errors
    context.close()


if __name__ == "__main__":
    with TemporaryDirectory() as tmp, serve(Path(tmp)/"preview.sqlite") as server, sync_playwright() as pw:
        Thread(target=server.serve_forever,daemon=True).start()
        try:
            with pw.chromium.launch(executable_path=os.getenv("CHROME_BIN")) as browser:
                for width in (360,768,1280):
                    run(browser,server,width)
                    print("PASS hosted lifecycle at",width)
        finally:
            server.shutdown()
