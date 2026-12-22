"""Isolated browser acceptance. Run from the repository root with PYTHONPATH=."""
import os
import secrets
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread

from playwright.sync_api import sync_playwright, expect

from hosted.preview import serve, schedule
from hosted.identity import dispatch
from hosted.phones import sync
from unittest.mock import patch
import json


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
        page.get_by_label("Passphrase (8 or more").fill(phrase)
    phrase=secrets.token_urlsafe(6)
    credentials()
    click("Start free trial")
    expect(page.locator("#once")).not_to_be_empty()
    click("Done")
    page.get_by_label("First name").fill("Sample")
    page.locator("#child summary").click()
    page.locator("#child input[name=number]").fill("+1"+"2025550108")
    page.locator("#child input[name=email]").fill("kid@example.org")
    page.locator("#child input[name=address]").fill("Example Road")
    click("Add child")
    click("Schedules")
    click("Use School")
    click("Save period")
    expect(page.locator("#lib-schedules")).to_contain_text("School · Priority 10")
    click("Apps")
    page.get_by_label("Search shared catalog").fill("Khan")
    click("Add to policy")
    page.get_by_label("App policy",exact=True).select_option(label="Optional · Learning")
    click("Save to policy")
    expect(page.locator("#builder")).to_be_hidden()
    click("New Required policy")
    page.get_by_label("Policy name").fill("Music essentials")
    page.get_by_label("Search apps or paste a Play link").fill("Apple Music")
    page.locator("#build").get_by_role("button",name="Add",exact=True).click()
    click("Save policy")
    expect(page.locator("#lib-apps")).to_contain_text("Music essentials")
    click("Family")
    click("Assign policies")
    dialog=page.locator("#builder")
    dialog.get_by_label("Required",exact=True).select_option(label="Music essentials")
    dialog.get_by_label("Optional",exact=True).select_option(label="Music")
    expect(dialog).to_contain_text("Required wins over Optional")
    click("School")
    dialog.get_by_label("Use School").check()
    dialog.get_by_label("Messages",exact=True).select_option(label="Receive only")
    click("Save assignments")
    expect(page.locator("#people")).to_contain_text("Music essentials")
    click("Edit child")
    page.locator("#person input[name=name]").fill("New name")
    page.locator("#person select").select_option(index=1)
    click("Save changes")
    expect(page.locator("#people")).to_contain_text("New name")
    click("Contacts")
    page.get_by_text("Contact policies and groups",exact=True).click()
    click("New group")
    page.get_by_label("Group name").fill("Friends")
    click("Create group")
    expect(dialog).to_contain_text("Choose a unique group name")
    page.get_by_label("Group name").fill("Team")
    click("Create group")
    expect(page.locator(".groupNames")).to_contain_text("Team")
    page.get_by_text("Groups for New name",exact=True).click()
    click("Edit groups")
    dialog.get_by_label("Team",exact=True).check()
    click("Save groups")
    expect(page.locator("#lib-contacts details")).to_contain_text("Team")
    click("New Contacts policy")
    dialog.get_by_label("Policy name").fill("Practice")
    dialog.get_by_label("Group · Team",exact=True).check()
    click("Save policy")
    expect(page.locator("#lib-contacts")).to_contain_text("Practice")
    fits()
    book=page.locator("#familyBook")
    expect(book.locator("article")).to_have_count(2)
    expect(book).to_contain_text("kid@example.org")
    book.locator("article").filter(has_text="New name").get_by_text("Edit contact").click()
    page.locator("#person input[name=address]").fill("New Street")
    click("Save changes")
    expect(book).to_contain_text("New Street")
    book.locator("article").filter(has_text="PARENT").get_by_text("Edit contact").click()
    page.locator("#person input[name=name]").fill("Example Parent")
    click("Save changes")
    expect(book).to_contain_text("Example Parent")
    fits()
    click("Family")
    click("Delete child")
    click("Go back")
    click("Delete child")
    click("Delete permanently")
    expect(page.locator("#people article")).to_have_count(0)
    expect(book.locator("article")).to_have_count(1)
    page.get_by_label("First name").fill("Demo")
    click("Add child")
    expect(page.locator("#people")).to_contain_text("Young Kids")
    fits()
    page.get_by_text("Advanced",exact=True).click()
    click("Edit rules")
    page.get_by_label("Bedtime").fill("20:30")
    page.get_by_label("Android package").fill("org.example.reader")
    click("Save rules")
    expect(page.locator("#people")).to_contain_text("20:30")
    click("Network protection")
    expect(page.locator("#resolver")).to_have_value("")
    page.get_by_label("Private DNS provider").select_option("custom")
    page.get_by_label("Private DNS hostname").fill("safe.example.org")
    page.get_by_text("Optional VPN lockdown",exact=True).click()
    page.get_by_label("VPN package name").fill("org.example.filter")
    fits()
    click("Save network settings")
    expect(page.locator("#network")).to_be_hidden()
    click("Network protection")
    expect(page.locator("#dnsHost")).to_have_value("safe.example.org")
    expect(page.locator("#vpnPackage")).to_have_value("org.example.filter")
    page.locator("#resolver").select_option("")
    click("Save network settings")
    expect(page.locator("#network")).to_be_hidden()
    expect(page.locator("#people")).to_contain_text("20:30")
    if width==768:
        cookie=next(c["value"] for c in context.cookies() if c["name"]=="kp_parent")
        def owner(op,**fields):
            return dispatch(server.db,cookie,dict(op=op,**fields),server.clock(),["https://example.org"])[0]
        current=owner("read")
        binding=dict(period=current["plan"]["id"],revision=current["revision"])
        owner("assign",child="Demo",rows={"everyday":{"background":"1"}},**binding)
        binding["revision"]=owner("read")["revision"]
        device,proof=secrets.token_hex(16),secrets.token_hex(32)
        with patch("segno.make") as encoder:
            owner("pair",child="Demo",**binding)
            ticket=json.loads(encoder.call_args.args[0])["ticket"]
        confirmation=sync(server.db,device,proof,{"ticket":ticket},server.clock())["confirmation"]
        owner("confirm",device=device,confirmation=confirmation,**binding)
        page.locator("#refresh").click()
        expect(page.locator("#people")).to_contain_text("SMS · Awaiting phone report")
        report=dict(owner=True,revision=owner("read")["revision"])
        for value in (False,True):
            sync(server.db,device,proof,dict(status=dict(report,exactAlarms=value,sms=value,
                 smsRead=value,smsReceive=value,smsSend=value)),server.clock())
            page.locator("#refresh").click()
            label="Default app and permissions reported" if value else "Kids Phone isn’t the default"
            page.get_by_text("SMS · "+label,exact=True).click()
            expect(page.get_by_text("Receive — "+("Yes" if value else "No"),exact=True)).to_be_visible()
            if value:
                expect(page.locator("#people")).not_to_contain_text("Alarms & reminders are off")
            else:
                expect(page.locator("#people")).to_contain_text("Alarms & reminders are off")
            fits()
        access=dict(kind="unlock",request=secrets.token_hex(16))
        sync(server.db,device,proof,access,server.clock())
        page.get_by_role("button",name="Review parent access",exact=True).click(timeout=12000)
        page.get_by_label("Your account passphrase").fill(phrase)
        click("Go back")
        expect(page.locator("#unlockPhrase")).to_have_value("")
        click("Review parent access")
        page.locator("#unlockMinutes").fill("3")
        page.get_by_label("Your account passphrase").fill(phrase)
        fits()
        click("Allow parent mode")
        expect(page.locator("#pending")).to_be_empty()
        expect(page.locator("#unlockPhrase")).to_have_value("")
        reply=sync(server.db,device,proof,access,server.clock())["decision"]
        assert reply["state"]=="approved" and reply["minutes"]==3
        companion="io.homeassistant.companion.android"
        sync(server.db,device,proof,dict(studioStatus=dict(period="Everyday",revision=owner("read")["revision"],
             apps={companion:"installed"},checks={companion:"controlMissing"})),server.clock())
        page.locator("#refresh").click()
        expect(page.get_by_text("Home Assistant · Installed · Force stop still allowed",exact=True)).to_be_visible()
        fits()
        entry=dict(name="Friend",number="+1"+"2025550111")
        sync(server.db,device,proof,dict(addressBook=True,suggestContact=entry),server.clock())
        page.get_by_text("Choose groups for Demo",exact=False).click(timeout=12000)
        page.locator("#pending").get_by_label("Team",exact=True).check()
        click("Approve for Demo")
        expect(page.locator("#pending")).to_be_empty()
        approved=next(c for c in owner("read")["contacts"] if c["number"]==entry["number"])
        assert approved["memberships"]=={"Demo":["Team"]}
        assert entry["number"] in sync(server.db,device,proof,{},server.clock())["policy"]["numbers"]
    if width==360:
        click("Parents")
        page.get_by_label("Invited username").fill("guest")
        click("Create invitation")
        expect(page.locator("#once")).not_to_be_empty()
        code=page.locator("#once").text_content()
        click("Done")
        other=browser.new_context()
        guest=other.new_page()
        guest.set_default_timeout(12000)
        guest.goto(origin)
        guest.get_by_label("Parent username").fill("guest")
        guest.get_by_label("Passphrase (8 or more").fill(secrets.token_urlsafe(24))
        guest.get_by_text("Join a family or recover access").click()
        guest.get_by_label("Invitation or recovery code").fill(code)
        guest.get_by_role("button",name="Join family").click()
        expect(guest.locator("#people")).to_contain_text("Demo")
        expect(guest.locator("#child")).to_be_hidden()
        expect(guest.locator('[data-tab="billing"]')).to_be_hidden()
        page.get_by_role("button",name="Remove access").click(timeout=12000)
        click("Remove")
        expect(guest.locator("#welcome")).to_be_visible(timeout=12000)
        other.close()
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
    backup_phrase=secrets.token_urlsafe(24)
    page.get_by_label("Backup passphrase").fill(backup_phrase)
    with page.expect_download() as download:
        click("Download encrypted backup")
    assert download.value.path().stat().st_size > 60 and "Example" not in download.value.path().read_text()
    click("Family")
    expect(page.locator("#people")).to_contain_text("Demo")
    expect(page.locator("#child")).to_be_hidden()
    assert page.request.post(origin+"/api",data={"op":"read"},headers={"Origin":"https://example.org"}).status == 403
    assert page.request.post(origin+"/api",data={"op":"tick"},headers={"Origin":origin}).status == 400
    if width==768:
        # Restore the exact file exported after cancellation into another empty trial.
        with browser.new_context(viewport={"width":width,"height":850}) as fresh:
            target=fresh.new_page()
            target.on("pageerror", lambda error: errors.append(str(error)))
            target.set_default_timeout(6000)
            target.goto(origin)
            target.get_by_label("Parent username").fill("destination")
            target.get_by_label("Passphrase (8 or more").fill(secrets.token_urlsafe(18))
            target.get_by_role("button",name="Start free trial").click()
            target.get_by_role("button",name="Done",exact=True).click()
            target.get_by_role("button",name="Subscription",exact=True).click()
            target.get_by_label("Backup passphrase").fill(backup_phrase)
            target.locator("#archive").set_input_files(download.value.path())
            target.get_by_role("button",name="Restore settings").click()
            expect(target.locator("#people")).to_contain_text("Demo")
            expect(target.locator("#people")).to_contain_text("No phone paired")
            target.get_by_role("button",name="Schedules",exact=True).click()
            expect(target.locator("#lib-schedules")).to_contain_text("School · Priority 10")
            target.get_by_role("button",name="Contacts",exact=True).click()
            target.get_by_text("Contact policies and groups",exact=True).click()
            expect(target.locator("#lib-contacts")).to_contain_text("Practice")
            target.get_by_text("Groups for Demo",exact=True).click()
            expect(target.locator("#lib-contacts .listing").filter(has_text="Friend")).to_contain_text("Team")
            print("PASS hosted archive download and restore with custom groups and schedules")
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
