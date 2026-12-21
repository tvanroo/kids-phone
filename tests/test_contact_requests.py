"""Temporary contact approvals are short, non-stacking and bound to one policy revision."""
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


def setup_home(h):
    h.state = initial("parent")
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={
        "requests": {"contact": {"enabled": True, "minutes": 120, "expires": 2, "cooldown": 3}}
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


NUMBER = "+1" + "2025550100"
OTHER = "+1" + "2025550101"


def ask(h, number=NUMBER):
    return dict(kind="contact", request=token_hex(16), number=number,
                status=dict(contactRequests=True, revision=h.state["revision"]))


def test_contact_lifecycle(home):
    h, phone, clock = home
    body = ask(h)
    rid = body["request"]
    first = h.phone(*phone, body)
    view = h.admin("parent", "read", {})["devices"][phone[0]]
    assert view["contactRequestsConfigured"] and view["status"]["contactRequests"]
    assert "contactGrant" not in first
    assert first["decision"] == dict(id=rid, device=phone[0], kind="contact", state="pending",
                                     number=NUMBER, minutes=60, created=clock[0], until=clock[0]+120,
                                     revision=h.state["revision"])
    clock[0] += 119
    assert h.phone(*phone, body)["decision"] == first["decision"]
    assert h.phone(*phone, ask(h))["decision"]["state"] == "busy"
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True, minutes=61))
    h.admin("parent", "decision", dict(id=rid, approve=True, minutes=5))
    with pytest.raises(ValueError):
        h.admin("parent", "decision", dict(id=rid, approve=True))
    grant = dict(id=rid, number=NUMBER, revision=h.state["revision"], minutes=5, until=clock[0]+300)
    assert h.phone(*phone, {})["contactGrant"] == grant
    extra = dict(kind="time", request=token_hex(16))
    assert h.phone(*phone, extra)["contactGrant"] == grant
    h.admin("parent", "decision", dict(id=extra["request"], approve=True))
    h = Household(json.loads(json.dumps(h.state)))
    clock[0] += 299
    reply = h.phone(*phone, body)
    assert reply["contactGrant"] == grant and reply["serverTime"] == clock[0]
    assert reply["decision"]["state"] == "approved" and "issuer" not in reply["decision"]
    assert reply["timeGrant"]["id"] == extra["request"]
    assert h.phone(*phone, ask(h))["decision"]["state"] == "busy"
    clock[0] += 1
    reply = h.phone(*phone, body)
    assert "contactGrant" not in reply and reply["decision"]["state"] == "expired"
    clock[0] += 31*86400
    assert h.phone(*phone, body)["decision"]["state"] == "expired"


def test_number_and_capability_binding(home):
    h, phone, _ = home
    h.admin("parent", "family", dict(numbers=[OTHER]))
    body = ask(h)
    for value in (OTHER, None, 4, "123", "+012345678", NUMBER + "\n", NUMBER + "７", NUMBER + "12345"):
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, number=value))
    rev = h.state["revision"]
    for flag, revision in ((True, rev-1), (True, float(rev)), (False, rev), (1, rev)):
        with pytest.raises(ValueError):
            h.phone(*phone, dict(body, status=dict(contactRequests=flag, revision=revision)))
    assert not h.state["requests"]
    h.phone(*phone, body)
    with pytest.raises(ValueError):
        h.phone(*phone, dict(body, number=OTHER))
    second = token_hex(16), token_hex(32)
    h.state["devices"][second[0]] = dict(child="Demo", keyHash=digest(second[1]), confirmed=True)
    with pytest.raises(ValueError):
        h.phone(*second, body)
    h.admin("parent", "decision", dict(id=body["request"], approve=True))
    assert NUMBER not in json.dumps(h.phone(*second, {}))
    assert NUMBER not in json.dumps(h.state["devices"])
    assert NUMBER not in json.dumps(h.state["events"])
    assert NUMBER not in json.dumps(h.phone(*phone, {})["policy"])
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
    assert h.phone(*phone, ask(h, OTHER))["decision"]["state"] == "cooldown"
    clock[0] += 1
    assert h.phone(*phone, ask(h))["decision"]["state"] == "pending"


@pytest.mark.parametrize("approve", [False, True])
def test_rights_and_policy_revision(home, approve):
    h, phone, _ = home
    body = ask(h)
    rid = body["request"]
    h.phone(*phone, body)
    required = {"manage", "profiles", "unlock", "contacts"}
    for excluded in required:
        rights = sorted(required - {excluded})
        h.state["permissions"]["helper"] = rights
        assert NUMBER not in json.dumps(h.admin("helper", "read", {}))
        with pytest.raises(PermissionError):
            h.admin("helper", "decision", dict(id=rid, approve=approve))
    h.state["permissions"]["helper"] = ["manage", "profiles", "unlock", "contacts"]
    assert rid in h.admin("helper", "read", {})["requests"]
    if approve:
        h.admin("helper", "decision", dict(id=rid, approve=True))
        assert "issuer" not in h.admin("parent", "read", {})["requests"][rid]
    h.admin("parent", "family", {"numbers": []})
    assert rid not in h.state["requests"]
    reply = h.phone(*phone, body)
    assert "contactGrant" not in reply and reply["decision"]["state"] == "expired"


def test_issuer_rights_revoked(home):
    h, phone, _ = home
    h.state["permissions"]["helper"] = ["manage", "profiles", "unlock", "contacts"]
    body = ask(h)
    h.phone(*phone, body)
    h.admin("helper", "decision", dict(id=body["request"], approve=True))
    h.admin("parent", "permissions", dict(user="helper", rights=["manage", "unlock"]))
    assert "contactGrant" not in h.phone(*phone, {})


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
        assert events == [{"kind": "contact"}]
        h.admin("parent", "decision", dict(id=body["request"], approve=True))
        assert "contactGrant" in await sync()
        user.is_active = False
        expired = await sync()
        assert "contactGrant" not in expired and expired["decision"]["state"] == "expired"
        user.is_active = True
        assert "contactGrant" not in await sync()


@pytest.mark.parametrize("mode", ["off", "receive"])
def test_texting_restrictions_withdraw_contact_grants_and_limit_delivery(home, mode):
    h, phone, _ = home
    h.admin("parent", "family", dict(numbers=[OTHER]))
    pending = ask(h)
    h.phone(*phone, pending)
    h.admin("parent", "decision", dict(id=pending["request"], approve=True, minutes=5))
    assert h.phone(*phone, {})["contactGrant"]["number"] == NUMBER
    h.admin("parent", "profile", dict(name="Young Kids", settings={"texting":mode}))
    revision = h.state["revision"]
    assert pending["request"] not in h.state["requests"]
    h.admin("parent", "permissions", dict(user="editor", rights=["manage","profiles"]))
    first = None
    for reported in (None, 1, "true", False, True, False, True):
        body = ask(h)
        if reported is not None:
            body["status"]["textingModes"] = reported
        reply = h.phone(*phone, body)
        assert reply["decision"]["state"] == "disabled" and "contactGrant" not in reply
        policy = reply["policy"]
        assert policy["texting"] == mode and policy["revision"] == revision
        assert policy["requests"]["contact"]["enabled"] is False
        targets = [OTHER] if mode == "receive" and reported is True else []
        assert policy["numbers"] == targets and list(policy["approvalPeriods"]) == targets
        rest = {k:v for k,v in policy.items() if k not in ("numbers","approvalPeriods")}
        if first is None:
            first = json.dumps(rest)
        assert first == json.dumps(rest)
        owner = h.admin("parent", "read", {})["devices"][phone[0]]
        assert owner["textingMode"] == mode and owner["contactRequestsConfigured"] is False
        assert owner["status"].get("textingModes") is (reported if type(reported) is bool else None)
        assert "textingMode" not in h.admin("editor", "read", {})["devices"][phone[0]]
    assert h.state["requests"] == {}
