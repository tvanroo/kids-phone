"""Isolated browser acceptance for the unified 3-tab (Kids · Requests · Settings) console."""
import json
import os
import re
import secrets
from pathlib import Path
from tempfile import TemporaryDirectory
from threading import Thread
from unittest.mock import patch

from playwright.sync_api import expect, sync_playwright

from hosted.identity import dispatch
from hosted.phones import sync
from hosted.preview import schedule, serve


def run(browser, server, width):
    origin = server.origin
    start = 1735689600  # Jan 1, 2025 UTC
    server.clock = lambda: start
    context = browser.new_context(viewport={"width": width, "height": 850})
    page = context.new_page()
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.set_default_timeout(5000)

    def click(label):
        page.get_by_role("button", name=label, exact=True).click()

    def pick(scope, label=None, option_text=None, index=None):
        trigger = scope.get_by_role("button", name=label, exact=True) if label is not None else scope.locator(".selectTrigger")
        expect(trigger).to_be_visible()
        trigger.click()
        picker = trigger.locator("xpath=ancestor::div[contains(concat(' ', normalize-space(@class), ' '), ' selectPicker ')][1]")
        menu = picker.locator(".comboMenu")
        expect(menu).to_be_visible()
        if option_text is not None:
            exact = menu.locator(".comboOptionMain").filter(has_text=re.compile(r"^" + re.escape(option_text) + r"$"))
            target = exact.first if exact.count() else menu.locator(".comboOption").filter(has_text=option_text).first
            target.click()
        elif index is not None:
            menu.locator(".comboOption").nth(index).click()
        expect(menu).to_be_hidden()

    def fits():
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        assert page.locator("select:visible").count() == 0

    # Screen 1: Clean 2-field Sign In by default, switchable to Start 14-Day Free Trial
    page.goto(origin)
    expect(page.locator("#registerFields")).to_be_hidden()
    fits()
    phrase = secrets.token_urlsafe(8)
    page.get_by_role("tab", name="Start 14-Day Free Trial", exact=True).click()
    expect(page.locator("#registerFields")).to_be_visible()
    page.locator('#access input[name="name"]').fill("demo" + str(width))
    page.locator('#access input[name="phrase"]').fill(phrase)
    click("Start 14-Day Free Trial")
    expect(page.locator("#once")).not_to_be_empty()
    click("Done")

    # Universal 4-tab navigation: Kids · Map · Requests · Settings
    nav_buttons = page.locator(".sideNav button")
    expect(nav_buttons).to_have_count(4)
    expect(page.locator('[data-tab="family"]')).to_contain_text("Kids")
    expect(page.locator('[data-tab="map"]')).to_contain_text("Map")
    expect(page.locator('[data-tab="requests"]')).to_contain_text("Requests")
    expect(page.locator('[data-tab="settings"]')).to_contain_text("Settings")
    fits()

    # Configure household country, timezone & parent contact in Settings
    page.locator('[data-tab="settings"]').click()
    page.locator("#localeRowSummary").click()
    page.locator("#countryInput").click()
    page.locator("#countryInput").fill("United States")
    page.locator("#countryCombo [role=option]").first.click()
    page.locator("#timezoneInput").click()
    page.locator("#timezoneInput").fill("Seattle")
    page.locator("#timezoneCombo [role=option]").first.click()
    page.locator("#timeFormatSeg button[data-val='12h']").click()
    click("Save Preferences")
    expect(page.locator("#localeSummary")).to_contain_text("United States")
    expect(page.locator("#localeSummary")).to_contain_text("12-hour")

    page.locator("#accountMethodsDetails summary").click()
    page.locator("#recoveryEmailInput").fill(f"owner{width}@example.com")
    page.locator("#recoveryPhoneInput").fill(f"206-555-{width:04d}"[:12])
    click("Save Sign-In & Recovery")
    expect(page.locator("#signInMethodsSub")).to_contain_text(f"owner{width}@example.com")

    page.locator("#myContactDetails summary").click()
    page.locator('#setupParent input[name="name"]').fill("  Alex   Rivera ")
    page.locator('#setupParent input[name="number"]').fill("206-555-0142")
    page.locator('#setupParent input[name="email"]').fill("alex@example.com")
    click("Save Parent Contact")
    expect(page.locator("#myContactSub")).to_contain_text("Alex Rivera · (206) 555-0142 · alex@example.com")
    fits()

    # Screen 2: Kids tab auto-shows Add Child when 0 children exist, then hides it once added
    page.locator('[data-tab="family"]').click()
    expect(page.locator("#child")).to_be_visible()
    expect(page.locator("#childHeading")).to_have_text("Add your first child")
    page.locator('#child input[name="name"]').fill("Sample")
    page.locator("#child summary").click()
    page.locator("#child input[name=number]").fill("+" + "1" + "2025550108")
    expect(page.locator("#childNumberHint")).to_contain_text("(202) 555-0108")
    page.locator("#child input[name=email]").fill("kid@example.org")
    page.locator("#child input[name=address]").fill("123 north example road, seattle, wa 98101")
    expect(page.locator("#child .addressHint")).to_contain_text("Will save as 123 N example Rd, seattle, WA 98101")
    page.locator("#profileCards button[data-profile='Older Kids']").click()
    expect(page.locator("#profiles")).to_have_value("Older Kids")
    page.locator("#profileCards button[data-profile='Young Kids']").click()
    expect(page.locator("#profiles")).to_have_value("Young Kids")
    click("Add Child")
    expect(page.locator("#child")).to_be_hidden()
    expect(page.locator("#people")).to_contain_text("Sample · Young Kids")
    expect(page.locator("#people")).to_contain_text("Connect Phone")
    fits()

    # Preview Kid's Home Screen modal from Summary Card
    page.locator(".previewLinkBtn").first.click()
    expect(page.locator("#homePreviewDialog")).to_be_visible()
    expect(page.locator("#homePreviewBody")).to_contain_text("FAMILY PHONE · SAMPLE")
    page.locator("#homePreviewBody").get_by_role("button", name="Bedtime", exact=True).click()
    expect(page.locator("#homePreviewBody")).to_contain_text("Bedtime")
    page.locator("#closeHomePreview").click()
    expect(page.locator("#homePreviewDialog")).to_be_hidden()

    # Drill into Child Detail (Screen 2 Left) & Screen 3 (1-Screen Policy Editor)
    click("Schedules & Apps")
    expect(page.locator("#childDetail")).to_be_visible()
    expect(page.locator("#childDetail")).to_contain_text("Everyday (Default)")
    expect(page.locator("#childDetail")).to_contain_text("School Hours")
    expect(page.locator("#childDetail")).to_contain_text("Bedtime")
    fits()

    click("+ Add Schedule")
    expect(page.locator("#policyEditorPage")).to_be_visible()
    expect(page.locator("#childDetail")).to_be_hidden()
    page.locator("#wpName").fill("After School")
    page.locator("#wpColors button[aria-label='blue']").click()
    page.locator("#wpStart").fill("15:00")
    page.locator("#wpEnd").fill("17:00")
    expect(page.locator("#wpScheduleHint")).to_contain_text("5:00 PM")
    page.locator("#policyEditorPage").get_by_role("button", name="Save", exact=True).click()
    expect(page.locator("#policyEditorPage")).to_be_hidden()
    expect(page.locator("#childDetail")).to_be_visible()
    expect(page.locator("#childDetail")).to_contain_text("After School")
    expect(page.locator("#childDetail")).to_contain_text("3:00 PM–5:00 PM")
    fits()

    # Clicking a calendar cell opens the spacious full-page editor (never a tiny clipped window)
    page.locator(".weeklyGrid .wgCell").first.click()
    expect(page.locator("#policyEditorPage")).to_be_visible()
    expect(page.locator("#childDetail")).to_be_hidden()
    grid_metrics = page.evaluate(
        """() => {
            const pageEl = document.getElementById('policyEditorPage');
            const gridEl = document.getElementById('wpAppsGrid');
            const cs = getComputedStyle(gridEl);
            return {
                pageHeight: pageEl.getBoundingClientRect().height,
                gridHeight: gridEl.getBoundingClientRect().height,
                maxHeight: cs.maxHeight,
                overflowY: cs.overflowY
            };
        }"""
    )
    assert grid_metrics["pageHeight"] > 450, grid_metrics
    assert grid_metrics["maxHeight"] == "none", grid_metrics
    assert grid_metrics["overflowY"] == "visible", grid_metrics
    fits()
    page.locator("#wpCancelBtn").click()
    expect(page.locator("#policyEditorPage")).to_be_hidden()
    expect(page.locator("#childDetail")).to_be_visible()

    # Edit Child & tucked Delete Child inside Edit Child modal
    click("Edit Child")
    expect(page.locator("#person input[name=number]")).to_have_value("(202) 555-0108")
    page.locator("#person input[name=name]").fill("Renamed")
    pick(page.locator("#person"), label="Profile", index=1)
    page.locator("#person").get_by_role("button", name="Save", exact=True).click()
    expect(page.locator("#childDetail")).to_contain_text("Renamed · Older Kids")

    click("Edit Child")
    click("Delete Child Profile")
    click("Go back")
    click("Edit Child")
    click("Delete Child Profile")
    click("Delete permanently")
    expect(page.locator("#kidsOverview")).to_be_visible()
    expect(page.locator("#child")).to_be_visible()
    page.locator('#child input[name="name"]').fill("Demo")
    click("Add Child")
    expect(page.locator("#people")).to_contain_text("Demo")
    click("Schedules & Apps")

    # Add a custom policy on Demo so backup/restore verifies custom weekly policies too
    click("+ Add Schedule")
    page.locator("#wpName").fill("Study Hour")
    page.locator("#wpStart").fill("16:00")
    page.locator("#wpEnd").fill("17:00")
    page.locator("#policyEditorPage").get_by_role("button", name="Save", exact=True).click()
    expect(page.locator("#childDetail")).to_contain_text("Study Hour")

    # Play Store Auto-Quarantine toggle & Web Safety DNS dialog
    play_switch = page.get_by_role("switch", name="Google Play Store")
    expect(play_switch).to_have_attribute("aria-checked", "true")
    play_switch.click()
    expect(page.locator("#childDetail")).to_contain_text("Blocked in Kid Mode")
    page.get_by_role("switch", name="Google Play Store").click()
    expect(page.locator("#childDetail")).to_contain_text("Allowed · Block new apps until approved")

    click("Change ›")
    expect(page.locator("#network")).to_be_visible()
    page.locator("#advancedWebFilterDetails > summary").click()
    pick(page.locator("#network"), label="Private DNS provider", option_text="Custom provider")
    page.get_by_label("Private DNS hostname").fill("safe.example.org")
    page.get_by_text("Optional VPN lockdown", exact=True).click()
    page.get_by_label("VPN package name").fill("org.example.filter")
    fits()
    click("Save Web Filter")
    expect(page.locator("#network")).to_be_hidden()
    expect(page.locator("#childDetail")).to_contain_text("Custom filter · safe.example.org")
    click("Change ›")
    if not page.locator("#advancedWebFilterDetails").evaluate("el => el.open"):
        page.locator("#advancedWebFilterDetails > summary").click()
    pick(page.locator("#network"), label="Private DNS provider", option_text="Cloudflare Families (Default · Block adult & unsafe sites)")
    click("Save Web Filter")
    expect(page.locator("#network")).to_be_hidden()

    # Return to Kids Overview
    click("← All Kids")
    expect(page.locator("#kidsOverview")).to_be_visible()

    # Screen 4 (Phone Health & Pairing) + Screen 5 (Requests & Audit Log) at width 768
    if width == 768:
        cookie = next(c["value"] for c in context.cookies() if c["name"] == "kp_parent")

        def owner(op, **fields):
            return dispatch(server.db, cookie, dict(op=op, **fields), server.clock(), ["https://example.org"])[0]

        current = owner("read")
        binding = dict(period=current["plan"]["id"], revision=current["revision"])
        device, proof = secrets.token_hex(16), secrets.token_hex(32)
        with patch("segno.make") as encoder:
            owner("pair", child="Demo", **binding)
            ticket = json.loads(encoder.call_args.args[0])["ticket"]
        confirmation = sync(server.db, device, proof, {"ticket": ticket, "deviceModel": "Galaxy S22+"}, server.clock())["confirmation"]
        owner("confirm", device=device, confirmation=confirmation, **binding)

        # Refresh & open full-page Phone Health & Controls — verify friendly model name and remote PIN reset
        page.locator('[data-tab="requests"]').click()
        click("Refresh")
        page.locator('[data-tab="family"]').click()
        click("Phone Status")
        health_page = page.locator("#phoneHealthPage")
        expect(health_page).to_be_visible()
        expect(health_page).to_contain_text("Demo’s Galaxy S22+")
        assert device[-6:] not in (health_page.text_content() or "")

        report = dict(owner=True, revision=owner("read")["revision"])
        locked = dict(
            report,
            managed=True,
            home=True,
            kiosk=True,
            activityGuard=True,
            dialerReady=True,
            phoneStateAccess=True,
            systemGuard=True,
            parent=False,
            lockInterrupted=False,
            exactAlarms=True,
            dns=True,
            vpn=False,
            vpnConfigured=False,
            networkJournal=True,
            networkSetupMatches=True,
        )
        sync(server.db, device, proof, dict(status=locked, deviceModel="Galaxy S22+", activePolicyName="Everyday", pinKind="pin"), server.clock())
        expect(health_page).to_contain_text("✓ Child Lock On", timeout=13000)
        expect(health_page).to_contain_text("✓ Ready")
        expect(health_page).to_contain_text("✓ Web filter on")
        expect(health_page).to_contain_text("Backup PIN")
        expect(health_page).to_contain_text("Unlock for 15 minutes")

        # Remotely set a new Backup PIN right from Phone Status
        health_page.locator(".healthControlRow").filter(has_text="Backup PIN").get_by_role("button", name="Change ›", exact=True).click()
        expect(page.locator("#deviceActionDialog")).to_be_visible()
        page.locator("#deviceNewSecret").fill("246810")
        page.locator("#deviceConfirmSecret").fill("246810")
        page.locator("#deviceActionPhrase").fill(phrase)
        click("Save PIN")
        expect(page.locator("#deviceActionDialog")).to_be_hidden()
        expect(health_page).to_contain_text("New Parent Unlock PIN queued for next check-in")

        # Verify phone sync receives PBKDF2 verifier (zero plaintext) and ack clears pending notice
        cmd_reply = sync(server.db, device, proof, dict(status=dict(locked, revision=owner("read")["revision"])), server.clock())
        assert len(cmd_reply.get("deviceCommands") or []) == 1
        pin_cmd = cmd_reply["deviceCommands"][0]
        assert pin_cmd["kind"] == "set_recovery_pin" and "246810" not in json.dumps(pin_cmd)
        sync(server.db, device, proof, dict(status=dict(locked, revision=owner("read")["revision"]), ackedDeviceCommands=[pin_cmd["id"]]), server.clock())
        expect(health_page).not_to_contain_text("queued for next check-in", timeout=13000)

        # Stale report & offline recovery while Phone Health is open
        server.clock = lambda: start + 900
        expect(health_page).to_contain_text("Waiting for a recent report", timeout=13000)
        server.clock = lambda: start
        sync(server.db, device, proof, dict(status=dict(locked, revision=owner("read")["revision"])), server.clock())
        expect(health_page).to_contain_text("✓ Child Lock On", timeout=13000)
        context.set_offline(True)
        expect(health_page).to_contain_text("Phone status unavailable while offline.", timeout=13000)
        context.set_offline(False)
        expect(health_page).to_contain_text("✓ Child Lock On", timeout=13000)
        page.locator("#closePhoneHealth").click()
        expect(page.locator("#people")).to_contain_text("Child Lock On")

        # Live Family Map + Historical Video-Scrub Timeline Replay
        sync(
            server.db,
            device,
            proof,
            {
                "status": dict(locked, revision=owner("read")["revision"]),
                "locationPoints": [
                    {"at": start - 900, "lat": 47.6062, "lon": -122.3321, "acc": 10, "speed": 1.2, "battery": 91},
                    {"at": start - 300, "lat": 47.6120, "lon": -122.3390, "acc": 8, "speed": 2.4, "battery": 89},
                    {"at": start - 30, "lat": 47.6165, "lon": -122.3450, "acc": 7, "speed": 0.0, "battery": 88},
                ],
            },
            server.clock(),
        )
        page.locator('[data-tab="map"]').click()
        expect(page.locator("#map")).to_be_visible()
        expect(page.locator("#mapKidsLegend")).to_contain_text("Demo", timeout=10000)
        expect(page.locator("#mapModePill")).to_have_text("Live GPS")
        page.locator("#mapScrubSlider").fill("350")
        page.locator("#mapScrubSlider").dispatch_event("input")
        expect(page.locator("#mapModePill")).to_have_text("Timeline Replay")
        page.locator("#mapGoLiveBtn").click()
        expect(page.locator("#mapModePill")).to_have_text("Live GPS")
        fits()

        # Quarantined Play Store download + Offline PIN Audit Event
        sync(
            server.db,
            device,
            proof,
            {
                "status": locked,
                "quarantinedApps": {"com.kiloo.subwaysurf": "Subway Surfers"},
                "auditEvents": [{"id": "aud-1001", "at": start, "event": "offline_unlock_success", "detail": "unlocked"}],
            },
            server.clock(),
        )
        page.locator('[data-tab="requests"]').click()
        click("Refresh")
        page.locator('[data-tab="family"]').click()
        expect(page.locator(".kidAlertBanner")).to_contain_text("1 new Play Store download waiting")
        expect(page.locator("#requestsBadge")).to_have_text("1")
        page.locator(".kidAlertBanner").get_by_role("button", name="Review", exact=True).click()
        expect(page.locator("#requests")).to_be_visible()
        expect(page.locator("#pending")).to_contain_text("Demo downloaded Subway Surfers")
        expect(page.locator("#pending")).to_contain_text("Demo’s Galaxy S22+")
        expect(page.locator("#auditLogList")).to_contain_text("Parent Mode unlocked (Backup PIN)")
        expect(page.locator("#auditLogList")).to_contain_text("Demo’s Galaxy S22+")
        fits()

        click("Approve App")
        expect(page.locator("#pending")).to_contain_text("All caught up")

        # Remote Parent Mode unlock request & withdrawal
        access = dict(kind="unlock", request=secrets.token_hex(16))
        sync(server.db, device, proof, access, server.clock())
        click("Refresh")
        click("Review Parent Access")
        page.locator("#unlockMinutes").fill("3")
        page.locator("#unlockPhrase").fill(phrase)
        fits()
        click("Allow Parent Mode")
        expect(page.locator("#pending")).to_contain_text("Parent Mode approved (3 min)")
        expect(page.locator("#unlockPhrase")).to_have_value("")
        reply = sync(server.db, device, proof, access, server.clock())["decision"]
        assert reply["state"] == "approved" and reply["minutes"] == 3
        click("Withdraw Approval")
        click("Withdraw")
        assert sync(server.db, device, proof, access, server.clock())["decision"]["state"] == "expired"

        # Contact suggestion approval
        entry = dict(name="Friend", number="+" + "1" + "2025550111")
        sync(server.db, device, proof, dict(addressBook=True, suggestContact=entry), server.clock())
        click("Refresh")
        click("Approve for Demo")
        assert entry["number"] in sync(server.db, device, proof, {}, server.clock())["policy"]["numbers"]

    # Multi-child shared settings & email-based co-parent invitation + licensed plan display at width 360
    if width == 360:
        page.locator('[data-tab="family"]').click()
        click("+ Add Child")
        expect(page.locator("#copyFromWrap")).to_be_visible()
        page.locator('#child input[name="name"]').fill("Ben")
        click("Add Child")
        expect(page.locator("#people")).to_contain_text("Ben")
        page.locator(".kidSummaryCard").filter(has_text="Ben").get_by_role("button", name="Schedules & Apps", exact=True).click()
        expect(page.locator("#childDetail")).to_contain_text("Matches Demo · identical schedule, apps & safety")
        expect(page.locator("#childDetail")).to_contain_text("Study Hour")
        fits()
        click("← All Kids")

        page.locator('[data-tab="settings"]').click()
        expect(page.locator("#restorePlayWeb")).to_be_visible()
        page.locator("#guardiansDetails summary").click()
        page.locator('#invite input[name="name"]').fill("viewer@example.org")
        pick(page.locator("#invite"), label="Access", option_text="View family and apps")
        click("Create Invitation")
        expect(page.locator("#once")).not_to_be_empty()
        code_text = page.locator("#once").text_content() or ""
        m = re.search(r"([A-Za-z0-9_-]{16,})", code_text.replace("https://familyphone.app/?invite=", " "))
        code = m.group(1) if m else code_text.strip()
        click("Done")

        other = browser.new_context(viewport={"width": 360, "height": 800})
        guest = other.new_page()
        guest.set_default_timeout(12000)
        guest.goto(origin + "/?invite=" + code)
        guest.locator('#access input[name="name"]').fill("viewer@example.org")
        guest.locator('#access input[name="phrase"]').fill(secrets.token_urlsafe(18))
        guest.get_by_role("button", name="Join family").click()
        expect(guest.locator("#people")).to_contain_text("Demo")
        expect(guest.locator("#openAddChild")).to_be_hidden()
        guest.locator('[data-tab="settings"]').click()
        expect(guest.locator("#billingGroup")).to_be_hidden()
        expect(guest.locator("#licensedPlanGroup")).to_be_visible()
        expect(guest.locator("#licensedPlanOwnerNote")).to_contain_text("demo360")
        expect(guest.locator("#advancedSettings")).to_be_hidden()

        page.get_by_role("button", name="Remove access").click(timeout=12000)
        click("Remove")
        expect(guest.locator("#welcome")).to_be_visible(timeout=12000)
        other.close()

    # Settings: switch home country to United Kingdom, test Subscription & Encrypted Backup
    page.locator('[data-tab="settings"]').click()
    if not page.locator("#localeForm").is_visible():
        page.locator("#localeRowSummary").click()
    page.locator("#countryInput").click()
    page.locator("#countryInput").fill("United Kingdom")
    page.locator("#countryCombo [role=option]").first.click()
    click("Save Preferences")
    expect(page.locator("#localeSummary")).to_contain_text("United Kingdom")
    fits()

    click("Subscribe Annual · $19.99/yr")
    click("Start $19.99/year")
    expect(page.locator("#value")).to_contain_text("$19.99")

    if width == 768:
        server.clock = lambda: start + 351 * 86400
        schedule(server)
        page.reload()
        page.locator('#access input[name="name"]').fill("demo" + str(width))
        page.locator('#access input[name="phrase"]').fill(phrase)
        click("Sign In")
        page.locator('[data-tab="settings"]').click()
        page.locator("#advancedSettings summary").click()
        expect(page.locator("#history")).to_contain_text("14d reminder")
    elif width == 1280:
        server.clock = lambda: start + 365 * 86400
        schedule(server)
        page.reload()
        page.locator('#access input[name="name"]').fill("demo" + str(width))
        page.locator('#access input[name="phrase"]').fill(phrase)
        click("Sign In")
        page.locator('[data-tab="settings"]').click()
        page.locator("#advancedSettings summary").click()
        expect(page.locator("#history article")).to_have_count(3)

    click("Turn off renewal")
    expect(page.locator("#term")).to_contain_text("Renewal off")
    click("Cancel subscription")
    click("Go back")
    click("Cancel subscription")
    fits()
    click("Cancel and refund $0.77" if width == 768 else "Cancel and refund $19.99")
    expect(page.locator("#value")).to_contain_text("Refund issued")

    if not page.locator("#archivePhrase").is_visible():
        page.locator("#advancedSettings summary").click()
    expect(page.locator("#history")).to_contain_text("refund")
    backup_phrase = secrets.token_urlsafe(24)
    page.get_by_label("Backup password").fill(backup_phrase)
    with page.expect_download() as download:
        click("Download encrypted backup")
    assert download.value.path().stat().st_size > 60

    page.locator('[data-tab="family"]').click()
    expect(page.locator("#people")).to_contain_text("Demo")
    assert page.request.post(origin + "/api", data={"op": "read"}, headers={"Origin": "https://example.org"}).status == 403
    assert page.request.post(origin + "/api", data={"op": "tick"}, headers={"Origin": origin}).status == 400

    if width == 768:
        with browser.new_context(viewport={"width": width, "height": 850}) as fresh:
            target = fresh.new_page()
            target.on("pageerror", lambda error: errors.append(str(error)))
            target.set_default_timeout(6000)
            target.goto(origin)
            target.get_by_role("tab", name="Start 14-Day Free Trial", exact=True).click()
            target.locator('#access input[name="name"]').fill("destination")
            target.locator('#access input[name="phrase"]').fill(secrets.token_urlsafe(18))
            target.get_by_role("button", name="Start 14-Day Free Trial", exact=True).click()
            target.get_by_role("button", name="Done", exact=True).click()
            target.locator('[data-tab="settings"]').click()
            target.locator("#advancedSettings summary").click()
            target.get_by_label("Backup password").fill(backup_phrase)
            target.locator("#archive").set_input_files(download.value.path())
            target.get_by_role("button", name="Restore settings", exact=True).click()
            expect(target.locator("#people")).to_contain_text("Demo")
            target.get_by_role("button", name="Schedules & Apps", exact=True).click()
            expect(target.locator("#childDetail")).to_contain_text("Everyday (Default)")
            target.locator('[data-tab="settings"]').click()
            expect(target.locator("#localeSummary")).to_contain_text("United Kingdom")
            print("PASS hosted encrypted backup export and restore")

    assert not errors, errors
    context.close()


if __name__ == "__main__":
    with TemporaryDirectory() as tmp, serve(Path(tmp) / "preview.sqlite") as server, sync_playwright() as pw:
        Thread(target=server.serve_forever, daemon=True).start()
        try:
            with pw.chromium.launch(executable_path=os.getenv("CHROME_BIN")) as browser:
                for width in (360, 768, 920, 1280):
                    run(browser, server, width)
                    print("PASS hosted lifecycle at", width)
        finally:
            server.shutdown()
