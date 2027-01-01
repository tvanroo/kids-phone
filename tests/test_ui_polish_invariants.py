"""Source-level and runtime fit-and-finish invariants so UI polish regressions fail CI."""
import json
from pathlib import Path
import re
import secrets
from unittest.mock import patch

from hosted.identity import dispatch, initialize
from hosted.phones import sync

ROOT = Path(__file__).resolve().parent.parent
ORIGIN = "https://familyphone.app"


def test_phone_sync_propagates_household_time_format_and_friendly_model(tmp_path):
    db = tmp_path / "polish.sqlite"
    initialize(db)
    now = 1800000000
    state, key = dispatch(db, "", {"op": "register", "name": "parent1", "phrase": secrets.token_urlsafe(18)}, now, [ORIGIN])
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Sam", "profile": "Older Kids"},
        now,
        [ORIGIN],
    )
    with patch("segno.make") as encode:
        state, _ = dispatch(
            db,
            key,
            {"op": "pair", "period": state["plan"]["id"], "revision": state["revision"], "child": "Sam"},
            now,
            [ORIGIN],
        )
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    dev, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, dev, proof, {"ticket": ticket, "deviceModel": "Galaxy S22+"}, now)
    state, _ = dispatch(
        db,
        key,
        {
            "op": "confirm",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "device": dev,
            "confirmation": pending["confirmation"],
        },
        now,
        [ORIGIN],
    )
    assert state["phones"][dev]["model"] == "Galaxy S22+"

    reply_default = sync(db, dev, proof, {"quarantinedApps": {"org.example.game": "Puzzle Quest"}}, now)
    assert reply_default.get("timeFormat") == "12h"
    assert reply_default.get("childName") == "Sam"

    state, _ = dispatch(db, key, {"op": "read"}, now, [ORIGIN])
    state, _ = dispatch(
        db,
        key,
        {
            "op": "quarantineDecision",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "device": dev,
            "package": "org.example.game",
            "decision": "approve",
        },
        now,
        [ORIGIN],
    )
    everyday = next(p for p in state["weeklyPolicies"]["Sam"] if p["isDefault"])
    assert "org.example.game" in everyday["apps"]

    dispatch(
        db,
        key,
        {"op": "preferences", "period": state["plan"]["id"], "revision": state["revision"], "timeFormat": "24h"},
        now,
        [ORIGIN],
    )
    reply_24h = sync(db, dev, proof, {}, now)
    assert reply_24h.get("timeFormat") == "24h"


def test_all_android_textfields_define_ime_action():
    kt_dirs = [
        ROOT / "android" / "app" / "src" / "main",
        ROOT / "android" / "agent" / "src" / "main",
        ROOT / "android" / "launcher" / "src" / "main",
    ]
    missing = []
    for base in kt_dirs:
        for kt in sorted(base.rglob("*.kt")):
            text = kt.read_text(encoding="utf-8")
            for match in re.finditer(r"\bOutlinedTextField\s*\(", text):
                idx = match.end()
                depth = 1
                while idx < len(text) and depth > 0:
                    ch = text[idx]
                    if ch == "(":
                        depth += 1
                    elif ch == ")":
                        depth -= 1
                    idx += 1
                call_block = text[match.start() : idx]
                if "imeAction" not in call_block:
                    line_no = text[: match.start()].count("\n") + 1
                    missing.append(f"{kt.relative_to(ROOT)}:{line_no}")
    assert not missing, f"OutlinedTextField missing imeAction: {missing}"


def test_web_js_has_no_unformatted_start_end_time_concatenations():
    raw_range_re = re.compile(r"\b(?:item|p|rule|win|w)\.start\s*\+\s*[\"']\s*[–-]")
    offenders = []
    for rel in ("hosted/app.js", "hosted/studio.js"):
        text = (ROOT / rel).read_text(encoding="utf-8")
        for m in raw_range_re.finditer(text):
            line_no = text[: m.start()].count("\n") + 1
            offenders.append(f"{rel}:{line_no}: {m.group(0)}")
    assert not offenders, f"Raw 24h time range bypassing formatClock: {offenders}"


def test_web_console_uses_unified_four_tab_navigation():
    html = (ROOT / "hosted" / "index.html").read_text(encoding="utf-8")
    tabs = re.findall(r'data-tab="([^"]+)"', html)
    assert tabs == ["family", "map", "requests", "settings"], f"Expected 4 unified tabs, got: {tabs}"


def test_no_raw_hex_device_suffixes_in_parent_surfaces():
    app_js = (ROOT / "hosted" / "app.js").read_text(encoding="utf-8")
    assert "device.slice(-6)" not in app_js
    assert "id.slice(-6)" not in app_js
    console_kt = (
        ROOT / "android" / "app" / "src" / "main" / "java" / "app" / "familyphone" / "ParentConsoleActivity.kt"
    ).read_text(encoding="utf-8")
    assert "takeLast(6)" not in console_kt


def test_no_unguarded_legacy_agent_name_in_unified_surfaces():
    offenders = []
    for rel in (
        "android/launcher/src/main/java/org/kidsphone/launcher/Home.kt",
        "android/agent/src/main/java/org/kidsphone/agent/ScheduleException.kt",
        "android/agent/src/main/java/org/kidsphone/agent/AppRequest.kt",
        "android/agent/src/main/java/org/kidsphone/agent/Main.kt",
    ):
        text = (ROOT / rel).read_text(encoding="utf-8")
        for idx, line in enumerate(text.splitlines(), 1):
            if "Family Phone Agent" in line and "isUnifiedApp" not in line and "else" not in line:
                prev = text.splitlines()[max(0, idx - 4) : idx]
                if not any("isUnifiedApp" in p for p in prev):
                    offenders.append(f"{rel}:{idx}: {line.strip()}")
    assert not offenders, f"Unguarded 'Family Phone Agent' copy in unified surfaces: {offenders}"


def test_policy_editor_never_uses_tiny_modal_or_embedded_webview():
    html = (ROOT / "hosted" / "index.html").read_text(encoding="utf-8")
    css = (ROOT / "hosted" / "style.css").read_text(encoding="utf-8")
    console_kt = (
        ROOT / "android" / "app" / "src" / "main" / "java" / "app" / "familyphone" / "ParentConsoleActivity.kt"
    ).read_text(encoding="utf-8")
    assert 'id="policyEditorPage"' in html
    assert 'id="policyEditorDialog"' not in html
    assert 'id="phoneHealthPage"' in html
    assert 'id="phoneHealthDialog"' not in html
    wp_grid_match = re.search(r"\.wpAppGrid\s*\{([^}]*)\}", css)
    assert wp_grid_match, "Missing .wpAppGrid rule in hosted/style.css"
    assert "max-height" not in wp_grid_match.group(1), wp_grid_match.group(1)
    assert "EmbeddedWebConsole" not in console_kt
    assert "android.webkit.WebView" not in console_kt


def test_kiosk_secondary_process_guard_and_remote_device_commands(tmp_path):
    import base64
    import hashlib

    auto_sync = (
        ROOT / "android" / "agent" / "src" / "main" / "java" / "org" / "kidsphone" / "agent" / "AutomaticSync.kt"
    ).read_text(encoding="utf-8")
    assert "getProcessName() != packageName" in auto_sync

    db = tmp_path / "remote_cmds.sqlite"
    initialize(db)
    now = 1800000000
    phrase = secrets.token_urlsafe(18)
    state, key = dispatch(db, "", {"op": "register", "name": "parentcmd", "phrase": phrase}, now, [ORIGIN])
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Sam", "profile": "Teens"},
        now,
        [ORIGIN],
    )
    with patch("segno.make") as encode:
        state, _ = dispatch(
            db,
            key,
            {"op": "pair", "period": state["plan"]["id"], "revision": state["revision"], "child": "Sam"},
            now,
            [ORIGIN],
        )
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    dev, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, dev, proof, {"ticket": ticket, "deviceModel": "Galaxy S22+"}, now)
    state, _ = dispatch(
        db,
        key,
        {"op": "confirm", "period": state["plan"]["id"], "revision": state["revision"], "device": dev, "confirmation": pending["confirmation"]},
        now,
        [ORIGIN],
    )

    # Remote PIN change derives exact PBKDF2-HMAC-SHA256 verifier and never stores plaintext PIN
    state, _ = dispatch(
        db,
        key,
        {
            "op": "deviceCommand",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "device": dev,
            "command": "set_recovery_pin",
            "isPassword": False,
            "value": "739182",
            "phrase": phrase,
        },
        now,
        [ORIGIN],
    )
    assert "New Parent Unlock PIN queued for next check-in" in state["phones"][dev]["pendingActions"]

    # Remote Lock into Kids Mode requires no passphrase friction and queues cleanly
    state, _ = dispatch(
        db,
        key,
        {
            "op": "deviceCommand",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "device": dev,
            "command": "lock_kids_mode",
        },
        now,
        [ORIGIN],
    )
    reply = sync(db, dev, proof, {}, now)
    cmds = reply["deviceCommands"]
    assert [c["kind"] for c in cmds] == ["set_recovery_pin", "lock_kids_mode"]
    pin_cmd = cmds[0]
    expected_b64 = base64.b64encode(
        hashlib.pbkdf2_hmac("sha256", b"739182", pin_cmd["salt"].encode("utf-8"), 600_000, dklen=32)
    ).decode("ascii")
    assert pin_cmd["verifier"] == expected_b64

    # Acknowledging clears pendingActions
    sync(db, dev, proof, {"ackedDeviceCommands": [c["id"] for c in cmds], "hasPin": False}, now)
    state, _ = dispatch(db, key, {"op": "read"}, now, [ORIGIN])
    assert state["phones"][dev]["pendingActions"] == []
    assert state["phones"][dev]["hasPin"] is False


def test_workflow_catch22_guards():
    guards_kt = (ROOT / "android/agent/src/main/java/org/kidsphone/agent/KioskGuards.kt").read_text()
    assert "fun ensureParentModeUnrestricted()" in guards_kt
    assert "if(rawBaseline==null)" in guards_kt

    supervisor_kt = (ROOT / "android/agent/src/main/java/org/kidsphone/agent/KioskSupervisor.kt").read_text()
    assert '"com.google.android.gms"' in supervisor_kt
    assert '"com.google.android.webview"' in supervisor_kt
    assert '"com.google.android.captiveportallogin"' in supervisor_kt
    assert "reconcileQuarantineSuspension" in supervisor_kt
    assert "clearAllQuarantineSuspensions" in supervisor_kt

    net_kt = (ROOT / "android/agent/src/main/java/org/kidsphone/agent/NetworkPolicy.kt").read_text()
    assert "fun updateOrApply(" in net_kt
    assert "fun syncManagedDnsWithPolicy()" in net_kt
    assert "fun forceClearAllAdminNetworkState()" in net_kt

    main_kt = (ROOT / "android/agent/src/main/java/org/kidsphone/agent/Main.kt").read_text()
    assert "Manifest.permission.ACCESS_FINE_LOCATION" in main_kt
    webusb_js = (ROOT / "hosted/webusb-setup.js").read_text()
    assert "android.permission.ACCESS_FINE_LOCATION" in webusb_js

    policy_kt = (ROOT / "android/agent/src/main/java/org/kidsphone/agent/Policy.kt").read_text()
    assert "fun Context.releaseAllDeviceOwnerProtections(" in policy_kt

    console_kt = (ROOT / "android/app/src/main/java/app/familyphone/ParentConsoleActivity.kt").read_text()
    assert "fun requestLockKidsMode()" in console_kt
    assert "Set Offline Backup PIN" in console_kt
    assert "ensureParentModeUnrestricted()" in console_kt

    sub_kt = (ROOT / "android/app/src/main/java/app/familyphone/ParentSubScreens.kt").read_text()
    assert "fun ensureAccountModifyAllowed(" in sub_kt
    assert "Add Google Account" in sub_kt


def test_email_and_phone_invites_contact_sync_and_licensed_owner(tmp_path):
    db = tmp_path / "invites_contacts.sqlite"
    initialize(db)
    now = 1800000000
    owner_phrase = secrets.token_urlsafe(18)
    state, owner_key = dispatch(
        db,
        "",
        {"op": "register", "name": "owner@example.com", "phrase": owner_phrase},
        now,
        [ORIGIN],
    )
    owner_handle = state["user"]
    assert state["accountEmail"] == "owner@example.com"
    assert owner_handle in state["planOwner"] and "owner@example.com" in state["planOwner"]

    # Update both email and phone via setAccountContact
    test_phone = "206-555-0142"
    state, _ = dispatch(
        db,
        owner_key,
        {"op": "setAccountContact", "email": "primary@example.com", "phone": test_phone},
        now,
        [ORIGIN],
    )
    assert state["accountEmail"] == "primary@example.com"
    assert "2065550142" in state["accountPhone"]

    # Update Your Parent Contact with name, phone, and email
    state, _ = dispatch(
        db,
        owner_key,
        {
            "op": "parentContact",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "parent": owner_handle,
            "name": "Toby Parent",
            "number": test_phone,
            "email": "contact@example.com",
        },
        now,
        [ORIGIN],
    )
    own_card = state["familyCards"][f"parent:{owner_handle}"]
    assert own_card["name"] == "Toby Parent"
    assert own_card["email"] == "contact@example.com"
    assert "2065550142" in own_card["number"]

    # Invite co-parent by EMAIL only (no pre-existing Family Phone username!)
    state, _ = dispatch(
        db,
        owner_key,
        {
            "op": "invite",
            "email": "coparent@example.org",
            "phone": "206-555-0188",
            "fullName": "Jordan Rivera",
            "role": "parent",
        },
        now,
        [ORIGIN],
    )
    invite_code = state["invitation"]
    assert invite_code
    assert state["inviteMeta"]["email"] == "coparent@example.org"

    # Co-parent joins directly using their email address (no username needed)
    co_phrase = secrets.token_urlsafe(18)
    co_state, co_key = dispatch(
        db,
        "",
        {"op": "join", "code": invite_code, "name": "coparent@example.org", "phrase": co_phrase},
        now + 5,
        [ORIGIN],
    )
    co_handle = co_state["user"]
    assert co_state["role"] == "parent"
    assert owner_handle in co_state["planOwner"]
    assert co_state["familyCards"][f"parent:{co_handle}"]["name"] == "Jordan Rivera"

    # Owner subscribes -> co-parent and paired child phone both see licensed status + planOwner
    owner_latest, _ = dispatch(db, owner_key, {"op": "read"}, now + 9, [ORIGIN])
    state, _ = dispatch(
        db,
        owner_key,
        {
            "op": "subscribe",
            "period": owner_latest["plan"]["id"],
            "revision": owner_latest["revision"],
            "interval": "annual",
            "accept": True,
        },
        now + 10,
        [ORIGIN],
    )
    assert state["planLicensed"] is True
    co_read, _ = dispatch(db, co_key, {"op": "read"}, now + 11, [ORIGIN])
    assert co_read["planLicensed"] is True
    assert owner_handle in co_read["planOwner"] and "contact@example.com" in co_read["planOwner"]
    assert co_read["planKind"] == "purchase"


def test_durable_location_history_ingest_and_locate_now(tmp_path):
    db = tmp_path / "locations.sqlite"
    initialize(db)
    now = 1800000000
    state, key = dispatch(
        db, "", {"op": "register", "name": "mapparent", "phrase": secrets.token_urlsafe(18)}, now, [ORIGIN]
    )
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Sam", "profile": "Older Kids"},
        now,
        [ORIGIN],
    )
    with patch("segno.make") as encode:
        state, _ = dispatch(
            db,
            key,
            {"op": "pair", "period": state["plan"]["id"], "revision": state["revision"], "child": "Sam"},
            now,
            [ORIGIN],
        )
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    dev, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, dev, proof, {"ticket": ticket, "deviceModel": "Galaxy S22+"}, now)
    state, _ = dispatch(
        db,
        key,
        {"op": "confirm", "period": state["plan"]["id"], "revision": state["revision"], "device": dev, "confirmation": pending["confirmation"]},
        now,
        [ORIGIN],
    )

    pts = [
        {"at": now - 1200, "lat": 47.6062, "lon": -122.3321, "acc": 12, "speed": 1.4, "battery": 92},
        {"at": now - 600, "lat": 47.6105, "lon": -122.3380, "acc": 9, "speed": 3.2, "battery": 90},
        {"at": now - 60, "lat": 47.6152, "lon": -122.3445, "acc": 8, "speed": 0.0, "battery": 89},
    ]
    reply = sync(db, dev, proof, {"locationPoints": pts}, now)
    assert reply["ackedLocationAt"] == now - 60
    assert reply["planOwner"] == "mapparent"

    # Re-ingesting duplicate timestamp is idempotent
    sync(db, dev, proof, {"locationPoints": [pts[-1]]}, now)

    read_state, _ = dispatch(db, key, {"op": "read"}, now, [ORIGIN])
    assert read_state["latestLocations"]["Sam"]["lat"] == 47.6152
    assert read_state["latestLocations"]["Sam"]["battery"] == 89

    hist_state, _ = dispatch(db, key, {"op": "locationHistory", "hours": 24}, now, [ORIGIN])
    sam_track = hist_state["action"]["locationHistory"]["tracks"]["Sam"]
    assert len(sam_track) == 3
    assert [row[0] for row in sam_track] == [now - 1200, now - 600, now - 60]

    # Locate Now queues immediate locate_now command for child phone
    loc_state, _ = dispatch(
        db,
        key,
        {"op": "locateNow", "period": read_state["plan"]["id"], "revision": read_state["revision"]},
        now,
        [ORIGIN],
    )
    assert loc_state["action"]["locatedDevices"] == 1
    cmd_reply = sync(db, dev, proof, {}, now + 1)
    assert any(c["kind"] == "locate_now" for c in cmd_reply.get("deviceCommands", []))


def test_multi_child_copy_from_copy_settings_and_also_apply_to(tmp_path):
    db = tmp_path / "multichild.sqlite"
    initialize(db)
    now = 1800000000
    state, key = dispatch(
        db, "", {"op": "register", "name": "multikid", "phrase": secrets.token_urlsafe(18)}, now, [ORIGIN]
    )
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Sam", "profile": "Older Kids"},
        now,
        [ORIGIN],
    )
    # Customize Sam with a custom policy & custom DNS
    sam_pols = list(state["weeklyPolicies"]["Sam"]) + [
        {
            "id": "pol-soccer",
            "name": "Soccer Practice",
            "color": "teal",
            "isDefault": False,
            "apps": ["com.google.android.deskclock"],
            "windows": [{"days": [2, 4], "start": "16:00", "end": "18:00"}],
        }
    ]
    state, _ = dispatch(
        db,
        key,
        {
            "op": "saveWeeklyPolicies",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "policies": sam_pols,
        },
        now,
        [ORIGIN],
    )
    state, _ = dispatch(
        db,
        key,
        {"op": "network", "period": state["plan"]["id"], "revision": state["revision"], "child": "Sam", "dns": "security.cloudflare-dns.com", "vpn": ""},
        now,
        [ORIGIN],
    )

    # Add Mia copying directly from Sam
    state, _ = dispatch(
        db,
        key,
        {
            "op": "child",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "name": "Mia",
            "profile": "Young Kids",
            "copyFrom": "Sam",
        },
        now,
        [ORIGIN],
    )
    assert any(p["name"] == "Soccer Practice" for p in state["weeklyPolicies"]["Mia"])
    assert state["rules"]["Mia"]["dns"] == "security.cloudflare-dns.com"

    # Individual edit on Sam ONLY does not mutate Mia
    sam_only = [
        dict(p, windows=[{"days": [1, 3], "start": "15:30", "end": "17:30"}]) if p["name"] == "Soccer Practice" else p
        for p in state["weeklyPolicies"]["Sam"]
    ]
    state, _ = dispatch(
        db,
        key,
        {
            "op": "saveWeeklyPolicies",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "policies": sam_only,
        },
        now,
        [ORIGIN],
    )
    mia_soccer = next(p for p in state["weeklyPolicies"]["Mia"] if p["name"] == "Soccer Practice")
    assert mia_soccer["windows"][0]["start"] == "16:00"

    # Editing policy with alsoApplyTo=["Mia"] updates Mia's matching policy too
    state, _ = dispatch(
        db,
        key,
        {
            "op": "saveWeeklyPolicies",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "policies": sam_only,
            "alsoApplyTo": ["Mia"],
            "editedPolicyId": "pol-soccer",
        },
        now,
        [ORIGIN],
    )
    mia_soccer_synced = next(p for p in state["weeklyPolicies"]["Mia"] if p["name"] == "Soccer Practice")
    assert mia_soccer_synced["windows"][0]["start"] == "15:30"

    # Change Sam's DNS and copy settings to Mia via copyChildSettings
    state, _ = dispatch(
        db,
        key,
        {"op": "network", "period": state["plan"]["id"], "revision": state["revision"], "child": "Sam", "dns": "family.cloudflare-dns.com", "vpn": ""},
        now,
        [ORIGIN],
    )
    state, _ = dispatch(
        db,
        key,
        {
            "op": "copyChildSettings",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "sourceChild": "Sam",
            "targetChildren": ["Mia"],
            "includePolicies": True,
            "includeApps": True,
            "includeSafety": True,
        },
        now,
        [ORIGIN],
    )
    assert state["rules"]["Mia"]["dns"] == "family.cloudflare-dns.com"


def test_landing_page_animated_map_replay_and_no_scrub_jargon():
    html = (ROOT / "hosted" / "index.html").read_text(encoding="utf-8")
    assert 'id="heroInteractiveMap"' in html and "landing-map.js" in html
    for i in range(1, 8):
        assert f"/media/slide-v2-0{i}.png" in html
    svg = (ROOT / "hosted" / "family-map-replay.svg").read_text(encoding="utf-8")
    assert "<animateMotion" in svg and "samMotionPath" in svg and "miaMotionPath" in svg
    assert 'id="dragHandCursor"' in svg
    server_py = (ROOT / "hosted" / "server.py").read_text(encoding="utf-8")
    assert '"/family-map-replay.svg"' in server_py
    privacy_html = (ROOT / "hosted" / "privacy.html").read_text(encoding="utf-8")
    assert "ACCESS_BACKGROUND_LOCATION" in privacy_html
    assert "90 days" in privacy_html
    assert "track continuous location history" not in privacy_html

    # Guard against internal 'scrub' dev jargon leaking into user-facing text
    visible_html = re.sub(r"<[^>]+>", " ", html)
    assert "scrub" not in visible_html.lower()
    assert "scrub" not in svg.lower()
    assert "scrub" not in privacy_html.lower()
    setup_html = (ROOT / "hosted" / "setup.html").read_text(encoding="utf-8")
    assert "scrub" not in setup_html.lower()
    map_kt = (ROOT / "android/app/src/main/java/app/familyphone/ParentMapScreen.kt").read_text(encoding="utf-8")
    for literal in re.findall(r'"([^"\n]*)"', map_kt):
        assert "scrub" not in literal.lower(), f"User-facing 'scrub' jargon in ParentMapScreen.kt: {literal}"


def test_background_location_prominent_disclosure_and_6tap_qr_provisioning(tmp_path):
    from aiohttp.test_utils import TestClient, TestServer
    import asyncio
    from hosted import provisioning, server

    # 1. Verify Google Play Prominent Disclosure exact required copy and gating across all Android location call sites
    school_kt = (ROOT / "android/contracts/src/org/kidsphone/School.kt").read_text(encoding="utf-8")
    assert "even when the app is closed or not in use" in school_kt
    assert "BACKGROUND_LOCATION_DISCLOSURE_TITLE" in school_kt

    for rel in (
        "android/agent/src/main/java/org/kidsphone/agent/Main.kt",
        "android/app/src/main/java/app/familyphone/ParentConsoleActivity.kt",
        "android/launcher/src/main/java/org/kidsphone/launcher/Home.kt",
    ):
        src = (ROOT / rel).read_text(encoding="utf-8")
        assert "BACKGROUND_LOCATION_DISCLOSURE_BODY" in src, f"Missing Prominent Disclosure in {rel}"
        assert '"Not Now"' in src and '"Continue"' in src, f"Missing explicit Continue / Not Now buttons in {rel}"

    # 2. Verify 6-tap Device Owner QR provisioning payload, SHA-256 checksum, SVG endpoint, and APK streaming
    fake_apk = tmp_path / "familyphone.apk"
    fake_apk.write_bytes(b"PK\x03\x04" + b"familyphone-signed-universal-apk-payload" * 64)

    payload = provisioning.build_provisioning_payload("https://familyphone.app", fake_apk)
    assert payload is not None
    assert payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME"] == "app.familyphone/org.kidsphone.agent.Admin"
    assert payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION"] == "https://familyphone.app/download/familyphone.apk"
    assert payload["android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED"] is True
    assert len(payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"]) == 43

    async def _exercise():
        app = server.application(tmp_path / "db.sqlite", "https://familyphone.app", apk_path=fake_apk)
        async with TestClient(TestServer(app)) as client:
            st = await client.get("/api/provisioning-status")
            assert st.status == 200
            st_json = await st.json()
            assert st_json["available"] is True

            qr_resp = await client.get("/api/provisioning-qr.svg")
            assert qr_resp.status == 200
            qr_svg = await qr_resp.text()
            assert "<svg" in qr_svg

            dl = await client.get("/download/familyphone.apk")
            assert dl.status == 200
            assert await dl.read() == fake_apk.read_bytes()

        # Also verify clean 404 / available=False when no APK is staged yet
        app_no_apk = server.application(tmp_path / "db2.sqlite", "https://familyphone.app", apk_path=tmp_path / "missing.apk")
        async with TestClient(TestServer(app_no_apk)) as client2:
            st2 = await client2.get("/api/provisioning-status")
            assert (await st2.json())["available"] is False
            assert (await client2.get("/api/provisioning-qr.svg")).status == 404
            assert (await client2.get("/download/familyphone.apk")).status == 404

    asyncio.run(_exercise())


def test_app_icon_sync_tenant_isolation_and_no_duplicate_same_name_web_tiles(tmp_path):
    from aiohttp.test_utils import TestClient, TestServer
    import asyncio
    import base64
    import subprocess
    from hosted import server

    # 1. Node unit verification of hosted/studio.js deduplication, disambiguation, and SVG icon rendering
    node_script = """
    const fs = require('fs');
    const vm = require('vm');
    const code = fs.readFileSync('hosted/studio.js', 'utf8');
    const ctx = { console, encodeURIComponent };
    vm.createContext(ctx);
    vm.runInContext(code, ctx);

    // Pre-pairing: zero duplicate labels across starter catalog
    const pre = ctx.buildPolicyEditorApps({ installedApps: {} }, 'Sam', [
      'com.google.android.GoogleCamera',
      'com.sec.android.app.camera',
      'com.google.android.calculator',
      'com.sec.android.app.popupcalculator'
    ]);
    const preLabels = pre.items.map(i => i.label);
    if (new Set(preLabels).size !== preLabels.length) {
      throw new Error('Duplicate pre-pairing labels: ' + JSON.stringify(preLabels));
    }

    // Paired Samsung phone: uninstalled Google Camera/Calculator/Clock ghosts in draft.apps must NEVER appear,
    // and two genuinely installed "Messages" apps must disambiguate cleanly.
    const state = {
      installedApps: {
        Sam: {
          'com.apple.android.music': 'Apple Music',
          'com.sec.android.app.popupcalculator': 'Calculator',
          'com.sec.android.app.camera': 'Camera',
          'com.sec.android.app.clockpackage': 'Clock',
          'solutions.tvr.cardbox': 'CardBox',
          'com.google.android.apps.messaging': 'Messages',
          'com.samsung.android.messaging': 'Messages'
        }
      }
    };
    const draftApps = [
      'com.apple.android.music',
      'com.sec.android.app.popupcalculator',
      'com.google.android.calculator',
      'com.google.android.GoogleCamera',
      'com.google.android.deskclock',
      'com.google.android.apps.messaging',
      'com.samsung.android.messaging'
    ];
    const paired = ctx.buildPolicyEditorApps(state, 'Sam', draftApps);
    const pairedLabels = paired.items.map(i => i.label);
    const expected = [
      'Apple Music',
      'Calculator',
      'Camera',
      'CardBox',
      'Clock',
      'Messages (Google)',
      'Messages (Samsung)'
    ];
    if (JSON.stringify(pairedLabels) !== JSON.stringify(expected)) {
      throw new Error('Unexpected paired labels: ' + JSON.stringify(pairedLabels));
    }
    if (paired.selected.has('com.google.android.GoogleCamera') || paired.selected.has('com.sec.android.app.camera')) {
      throw new Error('Stale uninstalled Camera ghost leaked into selected set');
    }

    const resolved = ctx.resolveVisiblePolicyApps(state, 'Sam', [...paired.selected]);
    if (JSON.stringify(resolved.map(r => r.label)) !== JSON.stringify(['Apple Music', 'Calculator', 'Messages (Google)', 'Messages (Samsung)'])) {
      throw new Error('Unexpected resolved labels: ' + JSON.stringify(resolved));
    }

    // Verify full-color SVG icons render valid <svg> for every app without url(#id) DOM collisions
    for (const item of paired.items) {
      const svg = ctx.appBrandIconSvg(item.pkg, item.label);
      if (!svg.startsWith('<svg ') || !svg.endsWith('</svg>') || svg.includes('url(#')) {
        throw new Error('Invalid or colliding-gradient SVG for ' + item.pkg);
      }
    }
    """
    subprocess.run(["node", "-e", node_script], cwd=ROOT, check=True)

    # 2. End-to-end server verification of global environment-observed app icon repository:
    #    - Legacy (tenant, pkg) table auto-migrates cleanly into global repository
    #    - Icons observed by one device become available globally across all households (including pre-pairing)
    #    - Newer app version observed in the environment triggers automatic icon refresh & new SHA digest
    valid_webp_v1 = b"RIFF\x18\x00\x00\x00WEBPVP8L\x0b\x00\x00\x00/\x00\x00\x00\x10\x07\x10\x11\x11\x88\x88\xfe\x07\x00"
    valid_webp_v2 = b"RIFF\x1a\x00\x00\x00WEBPVP8L\x0d\x00\x00\x00/\x00\x00\x00\x10\x07\x10\x22\x22\x44\x88\x88\xfe\x07\x00\x00"
    b64_webp_v1 = base64.b64encode(valid_webp_v1).decode("ascii")
    b64_webp_v2 = base64.b64encode(valid_webp_v2).decode("ascii")

    async def _exercise_icons():
        import sqlite3
        from contextlib import closing
        from hosted import app_icons

        db_file = tmp_path / "icons.sqlite"
        # Seed legacy per-tenant app_icons table first to verify seamless schema migration
        with closing(sqlite3.connect(db_file)) as con:
            con.execute(
                "CREATE TABLE app_icons (tenant TEXT NOT NULL, pkg TEXT NOT NULL, mime TEXT NOT NULL, data BLOB NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY (tenant, pkg))"
            )
            con.execute(
                "INSERT INTO app_icons VALUES ('legacy_t', 'com.sec.android.app.camera', 'image/webp', ?, 1790000000)",
                (sqlite3.Binary(valid_webp_v1),),
            )
            con.commit()

        app = server.application(db_file, ORIGIN)
        assert app_icons.get_icon(db_file, "com.sec.android.app.camera") is not None

        async with TestClient(TestServer(app)) as client:
            r1 = await client.post(
                "/api",
                json={"op": "register", "name": "house1", "phrase": secrets.token_urlsafe(18)},
                headers={"Origin": ORIGIN},
            )
            assert r1.status == 200
            s1 = await r1.json()
            c1 = r1.cookies["kp_parent"].value
            # Migrated Samsung Camera icon is already globally available in iconDigests even before pairing!
            assert "com.sec.android.app.camera" in s1["iconDigests"]

            r_child = await client.post(
                "/api",
                json={"op": "child", "period": s1["plan"]["id"], "revision": s1["revision"], "name": "Sam", "profile": "Older Kids"},
                headers={"Origin": ORIGIN},
                cookies={"kp_parent": c1},
            )
            s1 = await r_child.json()

            r_pair = await client.post(
                "/api",
                json={"op": "pair", "period": s1["plan"]["id"], "revision": s1["revision"], "child": "Sam"},
                headers={"Origin": ORIGIN},
                cookies={"kp_parent": c1},
            )
            s1 = await r_pair.json()
            ticket = json.loads(s1["action"]["payload"])["ticket"]

            dev, proof = secrets.token_hex(16), secrets.token_hex(32)
            p_res = await client.post(
                "/api/kids_phone/sync",
                json={"ticket": ticket, "deviceModel": "Galaxy S22+"},
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            conf = (await p_res.json())["confirmation"]
            await client.post(
                "/api",
                json={"op": "confirm", "period": s1["plan"]["id"], "revision": s1["revision"], "device": dev, "confirmation": conf},
                headers={"Origin": ORIGIN},
                cookies={"kp_parent": c1},
            )

            # Sync installedApps with version 10 -> server requests missingAppIcons
            sync_res = await client.post(
                "/api/kids_phone/sync",
                json={
                    "installedApps": {"solutions.tvr.cardbox": "CardBox", "com.apple.android.music": "Apple Music"},
                    "installedAppVersions": {"solutions.tvr.cardbox": 10, "com.apple.android.music": 100},
                },
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            sync_data = await sync_res.json()
            assert set(sync_data.get("missingAppIcons") or []) == {"solutions.tvr.cardbox", "com.apple.android.music"}

            # Upload real v10 icon for CardBox
            up_res = await client.post(
                "/api/kids_phone/icons",
                json={
                    "appIcons": {"solutions.tvr.cardbox": b64_webp_v1, "bad.pkg": "not-an-image"},
                    "appVersions": {"solutions.tvr.cardbox": 10},
                },
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            assert up_res.status == 200
            assert (await up_res.json())["packages"] == ["solutions.tvr.cardbox"]

            # Next sync at same version 10 does NOT re-request CardBox
            sync_res2 = await client.post(
                "/api/kids_phone/sync",
                json={
                    "installedApps": {"solutions.tvr.cardbox": "CardBox", "com.apple.android.music": "Apple Music"},
                    "installedAppVersions": {"solutions.tvr.cardbox": 10, "com.apple.android.music": 100},
                },
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            assert (await sync_res2.json()).get("missingAppIcons") == ["com.apple.android.music"]

            read_res1 = await client.post("/api", json={"op": "read"}, headers={"Origin": ORIGIN}, cookies={"kp_parent": c1})
            digest_v1 = (await read_res1.json())["iconDigests"]["solutions.tvr.cardbox"]
            assert len(digest_v1) == 10

            # Unauthenticated scraper is still blocked (403)
            anon_get = await client.get("/api/app-icon?pkg=solutions.tvr.cardbox")
            assert anon_get.status == 403

            # Another household (house2) immediately benefits from the global icon repository!
            r2 = await client.post(
                "/api",
                json={"op": "register", "name": "house2", "phrase": secrets.token_urlsafe(18)},
                headers={"Origin": ORIGIN},
            )
            c2 = r2.cookies["kp_parent"].value
            global_get = await client.get(f"/api/app-icon?pkg=solutions.tvr.cardbox&v={digest_v1}", cookies={"kp_parent": c2})
            assert global_get.status == 200
            assert "immutable" in global_get.headers.get("Cache-Control", "")
            assert await global_get.read() == valid_webp_v1

            # Now CardBox updates in the environment (version 20 > stored 10) -> server requests updated icon!
            sync_res3 = await client.post(
                "/api/kids_phone/sync",
                json={
                    "installedApps": {"solutions.tvr.cardbox": "CardBox"},
                    "installedAppVersions": {"solutions.tvr.cardbox": 20},
                },
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            assert (await sync_res3.json()).get("missingAppIcons") == ["solutions.tvr.cardbox"]

            await client.post(
                "/api/kids_phone/icons",
                json={"appIcons": {"solutions.tvr.cardbox": b64_webp_v2}, "appVersions": {"solutions.tvr.cardbox": 20}},
                headers={"X-Device": dev, "X-Device-Proof": proof},
            )
            read_res2 = await client.post("/api", json={"op": "read"}, headers={"Origin": ORIGIN}, cookies={"kp_parent": c1})
            digest_v2 = (await read_res2.json())["iconDigests"]["solutions.tvr.cardbox"]
            assert digest_v2 != digest_v1
            updated_get = await client.get(f"/api/app-icon?pkg=solutions.tvr.cardbox&v={digest_v2}", cookies={"kp_parent": c2})
            assert updated_get.status == 200
            assert await updated_get.read() == valid_webp_v2

    asyncio.run(_exercise_icons())


def test_og_image_endpoint_serves_png_and_handles_missing(tmp_path):
    import asyncio
    from aiohttp.test_utils import TestClient, TestServer
    from hosted.server import application

    async def exercise():
        db = tmp_path / "og.sqlite"
        apk = tmp_path / "familyphone.apk"
        apk.write_bytes(b"apk")
        app = application(db, "https://familyphone.app", apk_path=apk)
        async with TestClient(TestServer(app)) as client:
            r_miss = await client.get("/og-family-phone-1200x630.png")
            assert r_miss.status == 404
            og_file = tmp_path / "og-family-phone-1200x630.png"
            og_file.write_bytes(b"\x89PNG\r\n\x1a\n" + b"0" * 16)
            r_ok = await client.get("/og-family-phone-1200x630.png")
            assert r_ok.status == 200
            assert r_ok.headers["Content-Type"] == "image/png"
            assert "public, max-age=3600" in r_ok.headers["Cache-Control"]
            assert await r_ok.read() == og_file.read_bytes()

    asyncio.run(exercise())


def test_apple_app_site_association_served_as_json(tmp_path):
    import asyncio
    import json
    from aiohttp.test_utils import TestClient, TestServer
    from hosted.server import application

    async def check():
        app = application(tmp_path / "aasa.sqlite", "https://familyphone.app")
        async with TestClient(TestServer(app)) as client:
            for path in ("/.well-known/apple-app-site-association", "/apple-app-site-association"):
                resp = await client.get(path)
                assert resp.status == 200
                assert "application/json" in resp.headers.get("Content-Type", "")
                data = json.loads(await resp.text())
                assert data["webcredentials"]["apps"] == ["J997PDPCC4.app.familyphone"]

    asyncio.run(check())


def test_unlinked_videos_page_and_safe_media_route(tmp_path):
    import asyncio
    import json
    from aiohttp.test_utils import TestClient, TestServer
    from hosted.server import application

    media_dir = tmp_path / "videos"
    media_dir.mkdir()
    (media_dir / "videos-manifest.json").write_text(json.dumps({"videos": []}), encoding="utf-8")
    (media_dir / "sample.mp4").write_bytes(b"0123456789abcdef")
    (media_dir / "bad.exe").write_bytes(b"nope")

    async def check():
        app = application(tmp_path / "vids.sqlite", "https://familyphone.app", apk_path=tmp_path / "kids.apk")
        async with TestClient(TestServer(app)) as client:
            for page in ("/videos", "/videos/"):
                r = await client.get(page)
                assert r.status == 200
                assert "text/html" in r.headers.get("Content-Type", "")
                assert "noindex, nofollow" in await r.text()
            rm = await client.get("/videos/videos-manifest.json")
            assert rm.status == 200
            assert "application/json" in rm.headers.get("Content-Type", "")
            rv = await client.get("/videos/sample.mp4", headers={"Range": "bytes=0-3"})
            assert rv.status == 206
            assert "video/mp4" in rv.headers.get("Content-Type", "")
            assert await rv.read() == b"0123"
            assert (await client.get("/videos/bad.exe")).status == 404
            assert (await client.get("/videos/../secret.txt")).status == 404

    asyncio.run(check())


def test_landing_media_route_serves_png_and_rejects_traversal(tmp_path):
    import asyncio
    from aiohttp.test_utils import TestClient, TestServer
    from hosted.server import application

    media_dir = tmp_path / "media"
    media_dir.mkdir()
    (media_dir / "slide-v2-01.png").write_bytes(b"\x89PNG\r\n\x1a\nDEMO")
    (media_dir / "bad.svg").write_bytes(b"<svg/>")

    async def check():
        app = application(tmp_path / "media.sqlite", "https://familyphone.app", apk_path=tmp_path / "kids.apk")
        async with TestClient(TestServer(app)) as client:
            r = await client.get("/media/slide-v2-01.png")
            assert r.status == 200
            assert "image/png" in r.headers.get("Content-Type", "")
            assert (await r.read()).startswith(b"\x89PNG")
            assert (await client.get("/media/bad.svg")).status == 404
            assert (await client.get("/media/../secret.txt")).status == 404
            rjs = await client.get("/landing-map.js")
            assert rjs.status == 200
            assert "javascript" in rjs.headers.get("Content-Type", "")

    asyncio.run(check())


def test_no_user_facing_passphrase_jargon():
    """Ensure plain language 'password' is used across Web, iOS, and Android UI."""
    files = [
        ROOT / "hosted" / "index.html",
        ROOT / "hosted" / "app.js",
        ROOT / "hosted" / "delete-account.html",
        ROOT / "ios" / "FamilyPhone" / "Core" / "FamilyPhoneModels.swift",
    ]
    files += sorted((ROOT / "ios" / "FamilyPhone" / "Views").glob("*.swift"))
    files += sorted((ROOT / "android" / "app" / "src" / "main" / "java" / "app" / "familyphone").glob("*.kt"))
    offenders = []
    for path in files:
        text = path.read_text(encoding="utf-8")
        for m in re.finditer(r"passphrase", text, re.IGNORECASE):
            line_no = text[: m.start()].count("\n") + 1
            offenders.append(f"{path.relative_to(ROOT)}:{line_no}")
    assert not offenders, f"User-facing 'passphrase' copy found (use 'password'): {offenders}"





