"""Only a parent-designated package can receive a temporary launch grant."""
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from custom_components.kids_phone.policy import Household, digest, initial

APP = "org.example.reader"
OTHER = "org.example.music"
RIGHTS = {"manage", "profiles", "unlock"}


def enroll(h):
    device, key = token_hex(16), token_hex(32)
    h.state["devices"][device] = dict(child="Demo", keyHash=digest(key), confirmed=True)
    return device, key


def setup_home(h):
    h.state = initial("parent")
    h.admin("parent", "child", dict(name="Demo", profile="Older Kids", overrides={
        "apps": {APP:"ask", OTHER:"ask"},
        "requests": {"app": {"minutes": 120, "expires": 2, "cooldown": 3}}
    }))
    return enroll(h)


@pytest.fixture
def home(monkeypatch):
    clock = [1800000000]
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: clock[0])
    h = Household(initial("parent"))
    return h, setup_home(h), clock


def ask(h, package=APP):
    return dict(kind="app", request=token_hex(16), package=package,
                status=dict(appRequests=True, revision=h.state["revision"], apps={package:"paused"}))


def test_app_defaults_and_status(home):
    h, phone, _ = home
    rules = [profile["requests"]["app"] for profile in h.state["profiles"].values()]
    assert [(r["enabled"], r["minutes"]) for r in rules] == [(False,15), (True,15), (True,30)]
    h.phone(*phone, ask(h))
    view = h.admin("parent", "read", {})["devices"][phone[0]]
    assert view["appRequestsConfigured"] and view["status"]["appRequests"]
    assert view["status"]["apps"] == {APP:"paused"}
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={"apps":{APP:"ask"}}))
    assert h.phone(*phone, ask(h))["decision"]["state"] == "disabled"
    assert not h.admin("parent", "read", {})["devices"][phone[0]]["appRequestsConfigured"]


def test_scoped_grant_and_expiry(home):
    h, phone, clock = home
    sibling = enroll(h)
    body = ask(h)
    rid = body["request"]
    result = h.phone(*phone, body)
    assert "appGrant" not in result
    assert result["decision"] == dict(id=rid, device=phone[0], kind="app", state="pending",
        package=APP, minutes=60, created=clock[0], until=clock[0]+120, revision=h.state["revision"])
    assert h.phone(*phone, ask(h, OTHER))["decision"]["state"] == "busy"
    with pytest.raises(ValueError):
        h.phone(*phone, dict(body, package=OTHER))
    with pytest.raises(ValueError):
        h.phone(*sibling, body)
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True, minutes=61))
    h.admin("parent", "decision", dict(id=rid, approve=True, minutes=4))
    grant = dict(id=rid, package=APP, revision=h.state["revision"], minutes=4, until=clock[0]+240)
    assert h.phone(*phone, {})["appGrant"] == grant
    assert "appGrant" not in h.phone(*sibling, {})
    h = Household(json.loads(json.dumps(h.state)))
    clock[0] += 239
    again = h.phone(*phone, body)
    assert again["appGrant"] == grant and again["policy"]["apps"][APP] == "ask"
    assert "issuer" not in again["decision"]
    clock[0] += 1
    expired = h.phone(*phone, body)
    assert "appGrant" not in expired and expired["decision"]["state"] == "expired"


def test_invalid_target_and_legacy_requests(home):
    h, phone, clock = home
    body = ask(h)
    for value in ("org.example.unknown", "org.kidsphone.agent", APP+"\n", APP+"７", "a."+"b"*254, None, [], {}):
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, package=value))
    rev = h.state["revision"]
    for flag, revision in ((True, rev-1), (True, float(rev)), (False, rev), (1, rev)):
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, status=dict(appRequests=flag, revision=revision)))
    with pytest.raises(ValueError):
        h.phone(*phone, dict(kind="app", request=body["request"]))
    assert not h.state["requests"]
    h.state["requests"][body["request"]] = dict(kind="app", state="pending", device=phone[0],
                                                minutes=5, until=clock[0]+300)
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=body["request"], approve=True))
    assert "appGrant" not in h.phone(*phone, {})


@pytest.mark.parametrize("mode", ["allow", "hide", "block"])
def test_mode_change_withdraws_approval(home, mode):
    h, phone, _ = home
    body = ask(h)
    h.phone(*phone, body)
    h.admin("parent", "decision", dict(id=body["request"], approve=True))
    h.admin("parent", "child", dict(name="Demo", profile="Older Kids", overrides={"apps":{APP:mode}}))
    assert "appGrant" not in h.phone(*phone, {})
    assert h.phone(*phone, body)["decision"]["state"] == "expired"
    with pytest.raises(ValueError):
        h.phone(*phone, ask(h))


def test_decision_permissions_and_cooldown(home):
    h, phone, clock = home
    body = ask(h)
    h.phone(*phone, body)
    rid = body["request"]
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
    h.admin("parent", "permissions", dict(user="helper", rights=["manage","unlock"]))
    assert "appGrant" not in h.phone(*phone, {})


@pytest.mark.asyncio
async def test_ha_event_and_issuer_recheck(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant, callback
    from custom_components.kids_phone import async_setup_entry

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock(async_register_static_paths=AsyncMock())
    user = MagicMock(is_active=True, system_generated=False)
    auth = MagicMock(async_get_user=AsyncMock(return_value=user))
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
        assert events == [{"kind": "app"}]
        h.admin("parent", "decision", dict(id=body["request"], approve=True))
        assert "appGrant" in await sync()
        user.is_active = False
        expired = await sync()
        assert "appGrant" not in expired and expired["decision"]["state"] == "expired"
        user.is_active = True
        assert "appGrant" not in await sync()
