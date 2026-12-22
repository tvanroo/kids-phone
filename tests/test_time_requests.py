"""Per-phone extra time is distinct from an adult session and does not renew."""
import json
from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, initial


@pytest.fixture
def household(monkeypatch):
    clock = [1800000000]
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: clock[0])
    h = Household(initial("parent"))
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={
        "requests": {"time": {"minutes": 8, "cooldown": 3, "expires": 2}}}))
    phones = []
    for _ in range(2):
        device, key = token_hex(16), token_hex(32)
        qr = h.admin("parent", "pair", dict(child="Demo", hosts=["https://example.org"]))
        confirmation = h.phone(device, key, qr)["confirmation"]
        h.admin("parent", "confirm", dict(device=device, confirmation=confirmation))
        phones.append((device, key))
    return h, clock, *phones


def request():
    return {"kind": "time", "request": token_hex(16)}


def test_time_is_temporary_and_does_not_stack(household):
    h, clock, a, b = household
    body = request()
    first = h.phone(*a, body)
    assert "timeGrant" not in first
    assert first["decision"]["minutes"] == 8
    assert first["decision"]["until"] == clock[0] + 120
    clock[0] += 119
    assert h.phone(*a, body)["decision"] == first["decision"]
    assert h.phone(*a, request())["decision"]["state"] == "busy"
    decision = dict(id=body["request"], approve=True, minutes=5)
    h.admin("parent", "decision", decision)
    grant = {"id": body["request"], "minutes": 5, "until": clock[0] + 300}
    assert h.phone(*a, {})["timeGrant"] == grant
    assert "timeGrant" not in h.phone(*b, {})
    with pytest.raises(ValueError):
        h.phone(*b, body)
    with pytest.raises(ValueError):
        h.admin("parent", "decision", decision)
    h = Household(json.loads(json.dumps(h.state)))
    clock[0] += 299
    sync = h.phone(*a, body)
    assert sync["serverTime"] == clock[0]
    assert sync["timeGrant"] == grant
    assert sync["decision"]["state"] == "approved"
    assert sync["policy"] == first["policy"]
    assert h.phone(*a, request())["decision"]["state"] == "busy"
    clock[0] += 1
    expired = h.phone(*a, body)
    assert "timeGrant" not in expired
    assert expired["decision"]["state"] == "expired"
    assert not h.state["requests"]
    assert h.phone(*a, request())["decision"]["state"] == "pending"


def test_denied_and_expired_requests(household):
    h, clock, a, _ = household
    old = request()
    h.phone(*a, old)
    clock[0] += 120
    assert h.phone(*a, old)["decision"]["state"] == "expired"
    with pytest.raises(KeyError):
        h.admin("parent", "decision", dict(id=old["request"], approve=True))
    refused = request()
    h.phone(*a, refused)
    h.admin("parent", "decision", dict(id=refused["request"], approve=False))
    clock[0] += 179
    assert h.phone(*a, refused)["decision"]["state"] == "denied"
    assert h.phone(*a, request())["decision"]["state"] == "cooldown"
    assert "timeGrant" not in h.phone(*a, {})
    clock[0] += 1
    assert h.phone(*a, refused)["decision"]["state"] == "expired"
    assert h.phone(*a, request())["decision"]["state"] == "pending"


def test_authority_limits_and_revocation(household):
    h, _, a, _ = household
    body = request()
    h.phone(*a, dict(body, message="discard this", minutes=99))
    assert "discard this" not in json.dumps(h.state)
    decision = dict(id=body["request"], approve=True)
    for right in ("manage", "unlock"):
        h.admin("parent", "permissions", dict(user="helper", rights=[right]))
        with pytest.raises(PermissionError):
            h.admin("helper", "decision", decision)
    for value in (0, -1, True, 9):
        with pytest.raises(ValueError):
            h.admin("parent", "decision", dict(decision, minutes=value))
    h.admin("parent", "decision", decision)
    unlock = dict(request=token_hex(16), kind="unlock")
    result = h.phone(*a, unlock)
    assert result["decision"]["kind"] == "unlock"
    assert result["decision"]["state"] == "pending"
    assert result["timeGrant"]["minutes"] == 8
    h.admin("parent", "revoke", {"device": a[0]})
    assert not h.state["requests"] and a[0] not in h.state["devices"]
    with pytest.raises(KeyError):
        h.phone(*a, body)


@pytest.mark.parametrize("pending", [True, False])
def test_disabled_rule_cancels_inflight_grant(household, pending):
    h, _, a, _ = household
    body = request()
    h.phone(*a, body)
    if not pending:
        h.admin("parent", "decision", dict(id=body["request"], approve=True))
    for enabled in [False, True]:
        h.admin("parent", "profile", dict(name="Young Kids",
            settings={"requests": {"time": {"enabled": enabled}}}))
        reply = h.phone(*a, body)
        assert "timeGrant" not in reply
        assert reply["decision"]["state"] == ("expired" if enabled else "disabled")


@pytest.mark.parametrize("kind", ["unlock", "time"])
@pytest.mark.parametrize("cause", ["legacy", "removed"])
def test_approval_needs_current_reviewer(household, kind, cause):
    home, _, phone, _ = household
    rights = ["unlock", "manage"]
    home.admin("parent", "permissions", dict(user="helper", rights=rights))
    body = dict(request=token_hex(16), kind=kind)
    home.phone(*phone, body)
    home.admin("helper", "decision", dict(id=body["request"], approve=True, minutes=1))
    decision = home.phone(*phone, body)["decision"]
    assert decision["state"] == "approved" and "issuer" not in decision
    assert "issuer" not in home.admin("parent", "read", {})["requests"][body["request"]]
    if cause == "legacy":
        home.state["requests"][body["request"]].pop("issuer")
    else:
        remaining = ["unlock"] if kind == "time" else ["manage"]
        home.admin("parent", "permissions", dict(user="helper", rights=remaining))
        home.admin("parent", "permissions", dict(user="helper", rights=rights))
    restored = Household(json.loads(json.dumps(home.state)))
    reply = restored.phone(*phone, body)
    assert "timeGrant" not in reply
    assert reply["decision"]["state"] == "expired"
    assert reply["decision"]["minutes"] == 0


def test_shorter_parent_limit_invalidates_only_excess_approvals(household):
    home, _, first, second = household
    requests = []
    for phone, minutes in ((first, 5), (second, 2)):
        body = dict(request=token_hex(16), kind="unlock")
        home.phone(*phone, body)
        home.admin("parent", "decision", dict(id=body["request"], approve=True, minutes=minutes))
        requests.append(body)
    for limit in (2, 15):
        home.admin("parent", "child", dict(name="Demo", profile="Young Kids",
                                            overrides={"onlineMinutes":limit}))
    restored = Household(json.loads(json.dumps(home.state)))
    denied = restored.phone(*first, requests[0])["decision"]
    assert denied["state"]=="expired" and denied["minutes"]==0
    valid = restored.phone(*second, requests[1])["decision"]
    assert valid["state"]=="approved" and valid["minutes"]==2


def test_withdraw_unlock_binds_phone_and_approval_window(household):
    h, clock, a, b = household
    h.admin("parent","permissions",dict(user="reviewer",rights=["unlock"]))
    h.admin("parent","permissions",dict(user="manager",rights=["manage"]))
    body=dict(kind="unlock", request=token_hex(16))
    pending=h.phone(*a,body)["decision"]
    fields=dict(id=body["request"],device=a[0],child="Demo",minutes=2,until=pending["until"])
    with pytest.raises(ValueError):
        h.admin("parent","withdraw_unlock",fields)
    h.admin("parent","decision",dict(id=fields["id"],approve=True,minutes=2))
    with pytest.raises(PermissionError):
        h.admin("manager","withdraw_unlock",fields)
    for wrong in (dict(device=b[0]),dict(child="Other"),dict(minutes=1),dict(until=fields["until"]+1)):
        with pytest.raises(ValueError):
            h.admin("reviewer","withdraw_unlock",fields|wrong)
    assert h.phone(*a,body)["decision"]["state"]=="approved"
    h.admin("reviewer","withdraw_unlock",fields)
    assert h.state["events"][-1]["operation"]=="withdraw_unlock"
    with pytest.raises(ValueError):
        h.admin("reviewer","withdraw_unlock",fields)
    restored=Household(json.loads(json.dumps(h.state)))
    decision=restored.phone(*a,body)["decision"]
    assert decision["state"]=="expired" and decision["minutes"]==0 and "issuer" not in decision
    clock[0]+=121
    assert restored.phone(*b,body)["decision"]["state"]=="pending"
    restored.admin("parent","decision",dict(id=fields["id"],approve=True,minutes=2))
    with pytest.raises(ValueError):
        restored.admin("reviewer","withdraw_unlock",fields)
