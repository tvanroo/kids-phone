"""Schedule exceptions are short, non-stacking and bound to one policy revision."""
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


def setup_home(h):
    h.state = initial("parent")
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={
        "breaks": [{"days": [1], "start": f"{i:02}:00", "end": f"{i:02}:30"} for i in range(14)],
        "requests": {"schedule": {"enabled": True, "minutes": 120, "expires": 2, "cooldown": 3}}
    }))
    device, key = token_hex(16), token_hex(32)
    h.state["devices"][device] = dict(child="Demo", keyHash=digest(key), confirmed=True)
    return device, key


@pytest.fixture
def home(monkeypatch):
    clock = [1800000000]
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: clock[0])
    h = Household(initial("parent"))
    return h, setup_home(h), clock


def ask(h, scope="early"):
    return dict(kind="schedule", request=token_hex(16), scope=scope,
                status=dict(scheduleExceptions=True, revision=h.state["revision"]))


@pytest.mark.parametrize("scope", ["early", "late", "break:0", "break:13"])
def test_schedule_lifecycle(home, scope):
    h, phone, clock = home
    body = ask(h, scope)
    rid = body["request"]
    first = h.phone(*phone, body)
    view = h.admin("parent", "read", {})["devices"][phone[0]]
    assert view["scheduleRequestsConfigured"] and view["status"]["scheduleExceptions"]
    assert "scheduleGrant" not in first
    assert first["decision"] == dict(id=rid, device=phone[0], kind="schedule", state="pending",
                                     scope=scope, minutes=60, created=clock[0], until=clock[0]+120,
                                     revision=h.state["revision"])
    clock[0] += 119
    assert h.phone(*phone, body)["decision"] == first["decision"]
    assert h.phone(*phone, ask(h))["decision"]["state"] == "busy"
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True, minutes=61))
    h.admin("parent", "decision", dict(id=rid, approve=True, minutes=5))
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True))
    grant = dict(id=rid, scope=scope, revision=h.state["revision"], minutes=5, until=clock[0]+300)
    assert h.phone(*phone, {})["scheduleGrant"] == grant
    extra = dict(kind="time", request=token_hex(16))
    assert h.phone(*phone, extra)["scheduleGrant"] == grant
    h.admin("parent", "decision", dict(id=extra["request"], approve=True))
    h = Household(json.loads(json.dumps(h.state)))
    clock[0] += 299
    reply = h.phone(*phone, body)
    assert reply["scheduleGrant"] == grant and reply["serverTime"] == clock[0]
    assert reply["decision"]["state"] == "approved" and "issuer" not in reply["decision"]
    assert reply["timeGrant"]["id"] == extra["request"]
    assert h.phone(*phone, ask(h))["decision"]["state"] == "busy"
    clock[0] += 1
    reply = h.phone(*phone, body)
    assert "scheduleGrant" not in reply and reply["decision"]["state"] == "expired"
    clock[0] += 31*86400
    assert h.phone(*phone, body)["decision"]["state"] == "expired"


def test_reject_untrusted_inputs_and_scope_changes(home):
    h, phone, _ = home
    body = ask(h)
    for status in [{}, {"scheduleExceptions": True, "revision": 1},
                   {"scheduleExceptions": True, "revision": 2.0},
                   {"scheduleExceptions": 1, "revision": 2}]:
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, status=status))
    for scope in ["break:14", "break:01", "break:-1", "school", "", 1, None]:
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, scope=scope))
    assert not h.state["requests"]
    h.phone(*phone, body)
    with pytest.raises(ValueError):
        h.phone(*phone, dict(body, scope="late"))
    second = token_hex(16), token_hex(32)
    h.state["devices"][second[0]] = dict(child="Demo", keyHash=digest(second[1]), confirmed=True)
    with pytest.raises(ValueError):
        h.phone(*second, body)
    h.admin("parent", "decision", dict(id=body["request"], approve=True))
    assert "scheduleGrant" not in h.phone(*second, {})
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids",
                                    overrides={"requests": {"schedule": {"enabled": True}}}))
    with pytest.raises(ValueError):
        h.phone(*phone, ask(h, "break:0"))
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={}))
    assert h.phone(*phone, ask(h))["decision"]["state"] == "disabled"


def test_cooldown_and_pending_expiry(home):
    h, phone, clock = home
    body = ask(h)
    h.phone(*phone, body)
    clock[0] += 120
    assert h.phone(*phone, body)["decision"]["state"] == "expired"
    denied = ask(h)
    h.phone(*phone, denied)
    h.admin("parent", "decision", dict(id=denied["request"], approve=False))
    clock[0] += 179
    assert h.phone(*phone, denied)["decision"]["state"] == "denied"
    assert h.phone(*phone, ask(h, "late"))["decision"]["state"] == "cooldown"
    clock[0] += 1
    assert h.phone(*phone, ask(h))["decision"]["state"] == "pending"


@pytest.mark.parametrize("approve", [False, True])
def test_rights_and_policy_revision(home, approve):
    h, phone, _ = home
    body = ask(h)
    rid = body["request"]
    h.phone(*phone, body)
    for rights in [["manage", "profiles"], ["profiles", "unlock"], ["manage", "unlock"]]:
        h.state["permissions"]["helper"] = rights
        assert rid not in h.admin("helper", "read", {})["requests"]
        with pytest.raises(PermissionError):
            h.admin("helper", "decision", dict(id=rid, approve=approve))
    h.state["permissions"]["helper"] = ["manage", "profiles", "unlock"]
    assert rid in h.admin("helper", "read", {})["requests"]
    if approve:
        h.admin("helper", "decision", dict(id=rid, approve=True))
        assert "issuer" not in h.admin("parent", "read", {})["requests"][rid]
    h.admin("parent", "family", {"numbers": []})
    assert rid not in h.state["requests"]
    reply = h.phone(*phone, body)
    assert "scheduleGrant" not in reply and reply["decision"]["state"] == "expired"


def test_issuer_rights_revoked(home):
    h, phone, _ = home
    h.state["permissions"]["helper"] = ["manage", "profiles", "unlock"]
    body = ask(h)
    h.phone(*phone, body)
    h.admin("helper", "decision", dict(id=body["request"], approve=True))
    h.admin("parent", "permissions", dict(user="helper", rights=["manage", "unlock"]))
    assert "scheduleGrant" not in h.phone(*phone, {})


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
        assert events == [{"kind": "schedule"}]
        h.admin("parent", "decision", dict(id=body["request"], approve=True))
        assert "scheduleGrant" in await sync()
        user.is_active = False
        expired = await sync()
        assert "scheduleGrant" not in expired and expired["decision"]["state"] == "expired"
        user.is_active = True
        assert "scheduleGrant" not in await sync()
