"""A child's installation handoff authorizes neither launch nor APK installation."""
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


APP = "org.example.reader"
OTHER = "org.example.other"
RIGHTS = {"manage", "profiles", "unlock", "devices", "updates"}
PROTECTED = ("com.android.settings", "com.android.vending", "com.google.android.gm",
             "io.homeassistant.companion.android", "org.example.vpn")


def enroll(h):
    device, key = token_hex(16), token_hex(32)
    h.state["devices"][device] = dict(child="Demo", keyHash=digest(key), confirmed=True)
    return device, key


def setup_home(h):
    h.state = initial("parent")
    apps = {pkg:"install" for pkg in (APP, OTHER, *PROTECTED)}
    h.admin("parent", "child", dict(name="Demo", profile="Teens", overrides={
        "apps": apps, "vpn": "org.example.vpn",
        "requests": {"install": {"minutes": 120, "expires": 2, "cooldown": 3}}
    }))
    return enroll(h)


@pytest.fixture
def home(monkeypatch):
    clock = [1800000000]
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: clock[0])
    h = Household(initial("parent"))
    return h, setup_home(h), clock


def ask(h, package=APP, state="missing"):
    return dict(kind="install", request=token_hex(16), package=package,
                status=dict(installRequests=True, revision=h.state["revision"], apps={package:state}))


def test_only_reportable_missing_packages(home):
    h, phone, _ = home
    rules = [profile["requests"]["install"] for profile in h.state["profiles"].values()]
    assert [(r["enabled"], r["minutes"]) for r in rules] == [(False,15), (False,15), (True,15)]
    for pkg in (*PROTECTED, "org.example.unknown", "org.kidsphone.launcher"):
        with pytest.raises(ValueError):
            h.phone(*phone, ask(h, pkg))
    for status in ("hidden", "allowed", "unknown", "failed", "parent", None):
        with pytest.raises(ValueError):
            h.phone(*phone, ask(h, state=status))
    body = ask(h)
    for change in (dict(installRequests=1), dict(installRequests=False),
                   dict(revision=h.state["revision"]-1), dict(apps={OTHER:"missing"})):
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, status=dict(body["status"], **change)))
    apps = {f"com.example.app{i}":"hide" for i in range(40)}
    apps[APP] = "install"
    h.admin("parent", "child", dict(name="Demo", profile="Teens", overrides={"apps":apps}))
    with pytest.raises(ValueError):
        h.phone(*phone, ask(h))
    assert h.state["requests"] == {}
    h.admin("parent", "child", dict(name="Demo", profile="Older Kids", overrides={"apps":{APP:"install"}}))
    assert h.phone(*phone, ask(h))["decision"]["state"] == "disabled"
    assert not h.admin("parent", "read", {})["devices"][phone[0]]["installRequestsConfigured"]


def test_handoff_has_no_install_or_launch_authority(home):
    h, phone, clock = home
    sibling = enroll(h)
    body = ask(h)
    rid = body["request"]
    reply = h.phone(*phone, body)
    assert reply["decision"]["minutes"] == 60 and "installGrant" not in reply
    view = h.admin("parent", "read", {})["devices"][phone[0]]
    assert view["installRequestsConfigured"] and view["status"]["installRequests"]
    with pytest.raises(ValueError):
        h.phone(*phone, dict(body, package=OTHER))
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True, minutes=61))
    h.admin("parent", "decision", dict(id=rid, approve=True, minutes=4))
    grant = dict(id=rid, package=APP, revision=h.state["revision"], minutes=4, until=clock[0]+240)
    h = Household(json.loads(json.dumps(h.state)))
    again = h.phone(*phone, {})
    assert again["installGrant"] == grant and again["policy"] == reply["policy"]
    assert "apkApproval" not in again and "appGrant" not in again
    assert "installGrant" not in h.phone(*sibling, {})
    assert h.phone(*phone, ask(h, OTHER))["decision"]["state"] == "busy"
    with pytest.raises(ValueError):
        h.phone(*phone, dict(kind="app", request=token_hex(16), package=APP,
                             status=dict(appRequests=True, revision=h.state["revision"])))
    h.phone(*phone,body)
    artifact = dict(device=phone[0], package=APP, version=42, sha256=token_hex(32),
                    signer=token_hex(32), expectedRevision=h.state["revision"], expectedHandoff=body["request"])
    h.admin("parent", "apk_approval", artifact)
    result = h.phone(*phone, body)
    assert result["apkApproval"]["id"] != rid and result["installGrant"] == grant
    assert result["policy"]["apps"][APP] == "install"
    present=h.phone(*phone, dict(body, status=ask(h, state="hidden")["status"]))
    assert present["installGrant"]==grant and "apkApproval" not in present
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",artifact)
    clock[0] += 240
    expired = h.phone(*phone, body)
    assert "installGrant" not in expired and expired["decision"]["state"] == "expired"
    assert result["apkApproval"]["until"] == grant["until"]
    assert "apkApproval" not in expired


def test_no_legacy_requests_or_pending_after_install(home):
    h, phone, clock = home
    body = ask(h)
    rid = body["request"]
    with pytest.raises(ValueError):
        h.phone(*phone, dict(kind="install", request=rid))
    h.state["requests"][rid] = dict(kind="install", state="pending", device=phone[0],
                                    minutes=5, until=clock[0]+300)
    assert rid not in h.admin("parent", "read", {})["requests"]
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True))
    h.phone(*phone, body)
    h.phone(*phone, dict(status=ask(h, state="hidden")["status"]))
    assert rid not in h.admin("parent", "read", {})["requests"]
    assert h.phone(*phone, body)["decision"]["state"] == "expired"


@pytest.mark.parametrize("mode", ["allow", "ask", "hide", "block"])
def test_only_install_mode_is_requestable(home, mode):
    h, phone, _ = home
    body = ask(h)
    h.phone(*phone, body)
    h.admin("parent", "decision", dict(id=body["request"], approve=True))
    h.admin("parent", "child", dict(name="Demo", profile="Teens", overrides={"apps":{APP:mode}}))
    assert "installGrant" not in h.phone(*phone, {})
    with pytest.raises(ValueError):
        h.phone(*phone, ask(h))


def test_roles_revocation_and_cooldown(home):
    h, phone, clock = home
    body = ask(h)
    rid = body["request"]
    h.phone(*phone, body)
    for missing in RIGHTS:
        h.state["permissions"]["helper"] = sorted(RIGHTS - {missing})
        assert rid not in h.admin("helper", "read", {})["requests"]
        for approve in (True, False):
            with pytest.raises(PermissionError):
                h.admin("helper", "decision", dict(id=rid, approve=approve))
    h.state["permissions"]["helper"] = sorted(RIGHTS)
    h.admin("helper", "decision", dict(id=rid, approve=False))
    clock[0] += 179
    assert h.phone(*phone, ask(h, OTHER))["decision"]["state"] == "cooldown"
    clock[0] += 1
    next_body = ask(h, OTHER)
    h.phone(*phone, next_body)
    h.admin("helper", "decision", dict(id=next_body["request"], approve=True))
    h.admin("parent", "permissions", dict(user="helper", rights=["manage","unlock","profiles","devices"]))
    assert "installGrant" not in h.phone(*phone, {})


def test_exact_apk_approval_needs_matching_handoff(home):
    h, phone, _ = home
    sibling = enroll(h)
    body = ask(h)
    artifact = dict(device=phone[0], package=APP, version=42, sha256=token_hex(32),
                    signer=token_hex(32), expectedRevision=h.state["revision"], expectedHandoff=body["request"])
    h.phone(*phone, body)
    with pytest.raises(ValueError):
        h.admin("parent", "apk_approval", artifact)
    h.admin("parent", "decision", dict(id=body["request"], approve=True))
    for change in (dict(package=OTHER), dict(device=sibling[0])):
        with pytest.raises(ValueError):
            h.admin("parent", "apk_approval", dict(artifact, **change))
    h.state["permissions"]["helper"] = sorted(RIGHTS - {"unlock"})
    with pytest.raises(PermissionError):
        h.admin("helper", "apk_approval", artifact)
    h.state["permissions"]["helper"] = sorted(RIGHTS)
    h.admin("helper", "apk_approval", artifact)
    h.admin("parent", "permissions", dict(user="helper", rights=sorted(RIGHTS - {"unlock"})))
    h.admin("parent", "permissions", dict(user="helper", rights=sorted(RIGHTS)))
    assert "apkApproval" not in h.phone(*phone, body)
    h.admin("parent", "permissions", dict(user="helper", rights=sorted(RIGHTS - {"unlock"})))
    h.admin("parent", "apk_approval", artifact)
    assert "apkApproval" not in h.admin("helper", "read", {})["devices"][phone[0]]
    assert "apkApproval" in h.phone(*phone, body)
    # Replacing the request ID cannot transfer authority even on the same package.
    h.state["requests"][token_hex(16)] = h.state["requests"].pop(body["request"])
    assert "apkApproval" not in h.phone(*phone, {"status":body["status"]})
    with pytest.raises(ValueError):
        h.admin("parent", "apk_approval", artifact)


@pytest.mark.parametrize("case", ["stale","missing","old","unsupported"])
def test_decision_requires_recent_observation(home, case):
    h, phone, clock = home
    body = ask(h)
    h.phone(*phone, body)
    device=h.state["devices"][phone[0]]
    if case=="stale":
        device["last"]=clock[0]-3600
    elif case=="missing":
        device["status"].pop("apps")
    elif case=="old":
        device["status"]["revision"]-=1
    else:
        device["status"].pop("installRequests")
    with pytest.raises(ValueError):
        h.admin("parent","decision",dict(id=body["request"],approve=True))
    h.admin("parent","decision",dict(id=body["request"],approve=False))


@pytest.mark.asyncio
async def test_ha_event_and_issuer_recheck(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant, callback
    from custom_components.kids_phone import async_setup_entry

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock(async_register_static_paths=AsyncMock())
    user = MagicMock(is_active=True, system_generated=False)
    reviewer = MagicMock(is_active=True, system_generated=False)
    auth = MagicMock(async_get_user=AsyncMock(side_effect=lambda uid: reviewer if uid=="reviewer" else user))
    with patch.object(type(hass), "http", http, create=True), \
         patch.object(type(hass), "auth", auth, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command"):
        assert await async_setup_entry(hass, None)
        view = http.register_view.call_args.args[0]
        h = hass.data["kids_phone"]
        device, key = setup_home(h)
        h.state["requestEvents"] = True
        events = []

        @callback
        def received(event):
            events.append(dict(event.data))

        hass.bus.async_listen("kids_phone_request_pending", received)
        body = ask(h)

        async def sync():
            req = MagicMock(content_length=160, headers={"X-Device": device, "X-Device-Proof": key},
                            json=AsyncMock(return_value=body))
            response = await view.post(req)
            await hass.async_block_till_done()
            assert response.status == 200
            return json.loads(response.body)

        await sync()
        await sync()
        assert events == [{"kind": "install"}]
        h.state["permissions"]["reviewer"] = sorted(RIGHTS)
        h.admin("reviewer", "decision", dict(id=body["request"], approve=True))
        artifact = dict(device=device, package=APP, version=42, sha256=token_hex(32),
                        signer=token_hex(32), expectedRevision=h.state["revision"], expectedHandoff=body["request"])
        h.admin("parent", "apk_approval", artifact)
        result = await sync()
        assert "installGrant" in result
        body = {"apkClaim":result["apkApproval"]["id"],"status":body["status"]}
        reviewer.is_active = False
        expired = await sync()
        assert not {"apkClaimed", "apkApproval", "installGrant"}.intersection(expired)
        reviewer.is_active = True
        assert not {"apkClaimed", "apkApproval", "installGrant"}.intersection(await sync())
