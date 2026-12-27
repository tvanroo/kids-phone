from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, initial, effective, validate, endpoint


@pytest.fixture
def home():
    h = Household(initial("parent"))
    for p in h.state["profiles"].values():
        validate(p)
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids",
                                    numbers=["+1" + "2025550101"], overrides={"weekday": 10}))
    return h


def test_inheritance(home):
    home.admin("parent", "family", dict(numbers=["+1" + "2025550100"]))
    home.admin("parent", "profile", dict(name="Young Kids", settings={"weekday": 30, "weekend": 45}))
    p = effective(home.state, "Demo")
    assert len(p["numbers"]) == 2
    assert (p["weekday"], p["weekend"]) == (10, 45)
    assert not p["media"]["groups"]
    with pytest.raises(ValueError):
        home.admin("parent", "preview", dict(name="Young Kids", settings={"offlineMinutes": True}))


def test_privileges(home):
    with pytest.raises(PermissionError):
        home.admin("guest", "read", {})
    home.admin("parent", "permissions", dict(user="helper", rights=["unlock"]))
    view = home.admin("helper", "read", {})
    assert "numbers" not in view["children"]["Demo"]
    assert "family" not in view
    with pytest.raises(PermissionError):
        home.admin("helper", "permissions", dict(user="guest", rights=["manage"]))


def test_device_lifecycle(home):
    device, key, rid = token_hex(16), token_hex(32), token_hex(16)
    ticket = home.admin("parent", "pair", dict(child="Demo", hosts=["https://example.org"]))
    confirmation=home.phone(device, key, ticket)["confirmation"]
    assert home.phone(device,key,{})=={"pending":True}
    with pytest.raises(KeyError):
        home.phone(token_hex(16), token_hex(32), ticket)
    with pytest.raises(ValueError):
        home.phone(device, token_hex(32), {})
    assert not home.admin("parent","confirm",dict(device=device,confirmation="wrong"))["ok"]
    home.admin("parent", "confirm", dict(device=device, confirmation=confirmation))
    request = dict(kind="unlock", request=rid)
    assert home.phone(device, key, request)["decision"]["state"] == "pending"
    with pytest.raises(ValueError):
        home.admin("parent", "decision", dict(id=rid, approve=True, minutes=1440))
    decision = dict(id=rid, approve=True, minutes=5)
    home.admin("parent", "decision", decision)
    assert home.phone(device, key, request)["decision"]["minutes"] == 5
    with pytest.raises(ValueError):
        home.admin("parent", "decision", decision)
    home.admin("parent", "revoke", dict(device=device))
    with pytest.raises(KeyError):
        home.phone(device, key, {})


def test_expired_ticket(home, monkeypatch):
    ticket = home.admin("parent", "pair", dict(child="Demo", hosts=["https://example.org"]))
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: 10**11)
    with pytest.raises(ValueError):
        home.phone(token_hex(16), token_hex(32), ticket)


@pytest.mark.parametrize("url", ["http://example.org", "https://example.org/path", "https://example.org?x"])
def test_unsafe_urls(url):
    with pytest.raises(ValueError):
        endpoint(url)


def test_delegated_management_cannot_grant_missing_right(home):
    home.admin("parent", "permissions", dict(user="helper", rights=["manage"]))
    with pytest.raises(ValueError):
        home.admin("helper", "permissions", dict(user="guest", rights=["unlock"]))
    with pytest.raises(ValueError):
        home.admin("helper", "permissions", dict(user="parent", rights=[]))
    with pytest.raises(PermissionError):
        home.admin("helper", "child", dict(name="Demo", profile="Young Kids", numbers=[]))


def test_partial_edit_and_conflict(home):
    rev = home.state["revision"]
    home.admin("parent", "permissions", dict(user="helper", rights=["manage"]))
    view = home.admin("helper", "read", {})["children"]["Demo"]
    assert set(view) == {"profile"}
    home.admin("helper", "child", dict(name="Demo", profile="Young Kids"))
    assert len(effective(home.state,"Demo")["numbers"]) == 1
    with pytest.raises(ValueError):
        home.admin("parent", "family", dict(numbers=[], expectedRevision=rev))


def test_inherit_apps_and_clear_override(home):
    home.admin("parent", "profile", dict(name="Young Kids", settings={
        "apps":{"org.example.music":"allow", "org.example.reader":"allow"}}))
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids",
               overrides={"apps":{"org.example.music":"hide"}}))
    apps = effective(home.state,"Demo")["apps"]
    assert apps == {"org.example.music":"hide", "org.example.reader":"allow"}
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={}))
    assert effective(home.state,"Demo")["apps"]["org.example.music"] == "allow"


def test_school_zone_scope_and_fallback(home):
    from types import SimpleNamespace
    from custom_components.kids_phone.policy import attach_boundary
    home.admin("parent","permissions",dict(user="editor",rights=["profiles"]))
    edit=dict(name="Young Kids",settings={"school":{"zone":"zone.test"},"zones":["zone.test"]})
    with pytest.raises(PermissionError):
        home.admin("editor","profile",edit)
    home.admin("parent","profile",edit)
    response={"policy":effective(home.state,"Demo")}
    attach_boundary(response,lambda _:None)
    assert "boundary" not in response
    state=SimpleNamespace(state="0",attributes=dict(latitude=0,longitude=0,radius=90,persons=["demo"]))
    attach_boundary(response,lambda name:state if name=="zone.test" else None)
    assert response["boundary"]==dict(id="zone.test",latitude=0,longitude=0,radius=90)


def test_enrollment_needs_explicit_data_access(home):
    home.admin("parent","permissions",dict(user="helper",rights=["devices"]))
    args=dict(child="Demo",hosts=["https://example.org"])
    with pytest.raises(PermissionError):
        home.admin("helper","pair",args)
    home.admin("parent","permissions",dict(user="helper",rights=["devices","manage","location","contacts"]))
    ticket=home.admin("helper","pair",args)
    home.admin("parent","permissions",dict(user="helper",rights=[]))
    with pytest.raises(KeyError):
        home.phone(token_hex(16),token_hex(32),ticket)


def test_confirmation_attempt_limit(home):
    ticket=home.admin("parent","pair",dict(child="Demo",hosts=["https://example.org"]))
    uid=token_hex(16)
    home.phone(uid,token_hex(32),ticket)
    for _ in range(3):
        assert not home.admin("parent","confirm",dict(device=uid,confirmation="wrong"))["ok"]
    assert uid not in home.state["devices"]


def test_companion_reports_independent_freshness_without_location_values(home):
    from datetime import datetime, timezone
    from types import SimpleNamespace
    from custom_components.kids_phone.policy import companion_health
    def lookup(key):
        if key=="sensor.offline": return None
        ts=10 if key=="device_tracker.test" else 3590
        return SimpleNamespace(state="private",attributes={"latitude":0,"longitude":0},
                               last_reported=datetime.fromtimestamp(ts,timezone.utc))
    health=companion_health("device_tracker.test",["sensor.test","sensor.offline"],lookup,30,3600)
    assert health=={"tracker":{"status":"stale","last":10},
                    "sensors":[{"status":"unavailable"},{"status":"recent","last":3590}]}
    device=token_hex(16)
    home.state["devices"][device]={"child":"Demo","confirmed":True,"last":0}
    home.admin("parent","companion",dict(device=device,tracker="device_tracker.test"))
    home.admin("parent","permissions",dict(user="helper",rights=["devices"]))
    with pytest.raises(PermissionError):
        home.admin("helper","companion",dict(device=device,tracker=""))
    view=home.admin("helper","read",{})
    assert "companion" not in view["devices"][device]
    assert "events" not in view
    assert home.admin("parent","read",{})["devices"][device]["freshness"]=="stale"


def test_pending_replacement_preserves_deadline_attempts_and_device(home,monkeypatch):
    device,key=token_hex(16),token_hex(32)
    ticket=home.admin("parent","pair",dict(child="Demo",hosts=["https://example.org"]))
    values=iter((12,345,678))
    monkeypatch.setattr("secrets.randbelow",lambda limit:next(values))
    original=home.phone(device,key,ticket)["confirmation"]
    assert original=="00000012"
    record=home.state["devices"][device]
    deadline=record["expires"]
    challenge=record["challenge"]
    renew={"renewConfirmation":True}
    for invalid in ({"renewConfirmation":1},dict(renew,request=token_hex(16)),dict(renew,**ticket)):
        with pytest.raises(ValueError):
            home.phone(device,key,invalid)
    with pytest.raises(ValueError):
        home.phone(device,token_hex(32),renew)
    assert record["challenge"]==challenge
    def confirm(value):
        return home.admin("parent","confirm",dict(device=device,confirmation=value))["ok"]
    assert not confirm("wrong")
    replacement=home.phone(device,key,renew)["confirmation"]
    assert replacement=="00000345"
    assert record["expires"]==deadline and record["attempts"]==1
    assert home.phone(device,key,{})=={"pending":True}
    assert not confirm(original)
    home.phone(device,key,renew)
    assert record["attempts"]==2
    assert not confirm(replacement)
    assert device not in home.state["devices"]
    with pytest.raises(KeyError):
        home.phone(device,key,renew)


def test_expired_and_confirmed_devices_cannot_renew(home,monkeypatch):
    for confirmed in (True,False):
        device,key=token_hex(16),token_hex(32)
        ticket=home.admin("parent","pair",dict(child="Demo",hosts=["https://example.org"]))
        code=home.phone(device,key,ticket)["confirmation"]
        if confirmed:
            home.admin("parent","confirm",dict(device=device,confirmation=code))
            result=home.phone(device,key,{"renewConfirmation":True})
            assert "policy" in result and "confirmation" not in result
        else:
            deadline=home.state["devices"][device]["expires"]
            monkeypatch.setattr("custom_components.kids_phone.policy.time.time",lambda: deadline)
            with pytest.raises(ValueError):
                home.phone(device,key,{"renewConfirmation":True})


def test_restricted_zone_sources_overrides_and_profile_cleanup(home):
    import json

    zone = "zone.example"
    settings = dict(school=dict(zone=zone), zones=[zone])
    home.admin("parent", "permissions", dict(user="editor", rights=["profiles", "manage"]))
    home.admin("parent", "profile", dict(name="Teens", settings=settings))
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides=settings))
    response = home.admin("editor", "read", {})
    assert zone not in json.dumps(response)
    assert response["profiles"]["Teens"]["zoneRestricted"]
    assert response["profiles"]["Young Kids"]["editRestricted"]
    assert response["children"]["Demo"]["zoneRestricted"]
    for op, args in [
        ("preview", dict(name="Copy", source="Teens", settings={})),
        ("profile", dict(name=" Teens ", source="Older Kids", settings={})),
        ("reset", dict(name="Teens")),
        ("profile", dict(name="Young Kids", settings={"weekday":40})),
        ("child", dict(name="Demo", profile="Young Kids", overrides={})),
        ("profile", dict(name="Older Kids", settings={"zones":[zone]})),
    ]:
        with pytest.raises(PermissionError):
            home.admin("editor", op, args)
    assert home.admin("parent", "read", {})["children"]["Demo"]["overrides"] == settings
    absent = dict(zone_exists=lambda key: False)
    assert home.admin("parent", "read", {}, **absent)["children"]["Demo"]["zoneMissing"]
    with pytest.raises(PermissionError):
        home.admin("parent", "pair", dict(child="Demo", hosts=["https://example.org"]), **absent)
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={}), **absent)
    home.admin("parent", "reset", dict(name="Teens"), **absent)
    assert zone not in json.dumps(home.admin("parent", "read", {}))


def enrolled_policy(home, child):
    device, key = token_hex(16), token_hex(32)
    ticket = home.admin("parent", "pair", dict(child=child, hosts=["https://example.org"]))
    code = home.phone(device, key, ticket)["confirmation"]
    home.admin("parent", "confirm", dict(device=device, confirmation=code))
    return lambda: home.phone(device, key, {})["policy"]


def test_music_access_and_minutes_are_independent_per_child(home):
    pkg = "com.apple.android.music"
    profile = "Young Kids"
    assert all("explicitFilter" not in p and pkg not in p["apps"]
               for p in home.state["profiles"].values())
    home.admin("parent", "profile", dict(name=profile, settings={
        "apps":{pkg:"allow"}, "appMinutes":{pkg:15}}))
    home.admin("parent", "child", dict(name="Second", profile=profile, overrides={
        "apps":{pkg:"allow"}, "appMinutes":{pkg:7}}))
    first, second = enrolled_policy(home, "Demo"), enrolled_policy(home, "Second")
    assert first()["apps"][pkg] == second()["apps"][pkg] == "allow"
    home.admin("parent", "profile", dict(name=profile, settings={"apps":{pkg:"block"}}))
    a, b = first(), second()
    assert a["apps"][pkg] == "block" and a["appMinutes"][pkg] == 15
    assert b["apps"][pkg] == "allow" and b["appMinutes"][pkg] == 7
    home.admin("parent", "child", dict(name="Second", profile=profile, overrides={}))
    restored = second()
    assert restored["apps"][pkg] == "block" and restored["appMinutes"][pkg] == 15
    assert "explicitFilter" not in restored


@pytest.mark.parametrize("op,args", [
    ("reset", dict(name="Young Kids")),
    ("profile", dict(name="Young Kids", settings={"weekday":35})),
    ("child", dict(name="Demo", profile="Older Kids")),
    ("family", dict(numbers=[])),
])
def test_retired_filter_preserves_wire_until_edit(home, op, args):
    import json
    profile = home.state["profiles"]["Young Kids"]
    stale = profile.pop("staleMinutes")
    profile.update(explicitFilter=True, staleMinutes=stale)
    home.state["children"]["Demo"]["overrides"]["explicitFilter"] = False
    sync = enrolled_policy(home, "Demo")
    previous = sync()
    assert previous["explicitFilter"] is False
    assert list(previous).index("explicitFilter") < list(previous).index("staleMinutes")
    assert "explicitFilter" not in effective(home.state, "Demo")
    assert "explicitFilter" not in json.dumps(home.admin("parent","read",{}))
    preview = home.admin("parent","preview",dict(name="Young Kids",settings={"weekday":35}))
    assert "explicitFilter" not in preview["profile"]
    for operation in ("profile","preview"):
        with pytest.raises(ValueError):
            home.admin("parent",operation,dict(name="Young Kids",settings={"explicitFilter":False}))
    with pytest.raises(ValueError):
        home.admin("parent","child",dict(name="Demo",profile="Young Kids",overrides={"explicitFilter":True}))
    assert json.dumps(sync()) == json.dumps(previous)
    home.admin("parent",op,args)
    current = sync()
    assert current["revision"] == previous["revision"] + 1
    assert "explicitFilter" not in current
    assert "explicitFilter" not in json.dumps(home.state)
    assert current["weekday"] == 10
    assert current["approvalPeriods"] == previous["approvalPeriods"]


def test_texting_legacy_payload_keeps_exact_field_order_until_edit(home):
    import json
    from custom_components.kids_phone.policy import digest

    profile = home.state["profiles"]["Young Kids"]
    profile.pop("texting")
    child = home.state["children"]["Demo"]
    before = dict(profile, **child["overrides"], schema=1, revision=home.state["revision"],
                  numbers=child["numbers"], approvalPeriods=home.state["approvalPeriods"]["Demo"])
    device, key = token_hex(16), token_hex(32)
    home.state["devices"][device] = dict(child="Demo", confirmed=True, keyHash=digest(key))
    assert home.admin("parent", "read", {})["profiles"]["Young Kids"]["texting"] == "approved"
    assert effective(home.state, "Demo")["texting"] == "approved"
    for flag in (False, True):
        payload = home.phone(device, key, {"status": {"textingModes": flag}})["policy"]
        assert json.dumps(payload) == json.dumps(before)
    home.admin("parent", "profile", dict(name="Young Kids", settings={"weekday": 40}))
    after = home.phone(device, key, {})["policy"]
    assert after["revision"] == before["revision"] + 1 and after["texting"] == "approved"
    assert after["approvalPeriods"] == before["approvalPeriods"]


def test_texting_inheritance_and_approval_continuity(home):
    import json
    phone = "+1" + "2025550100"
    home.admin("parent", "family", dict(numbers=[phone]))
    home.admin("parent", "child", dict(name="Sibling", profile="Young Kids", overrides={"texting":"approved"}))
    before = effective(home.state, "Demo")["approvalPeriods"]
    sibling = effective(home.state, "Sibling")["approvalPeriods"]
    for mode in ("receive", "off"):
        home.admin("parent", "profile", dict(name="Young Kids", settings={"texting":mode}))
        current = effective(home.state, "Demo")
        assert current["texting"] == mode
        assert current["approvalPeriods"] == (before if mode=="receive" else {})
        assert current["numbers"] == (list(before) if mode=="receive" else [])
        assert effective(home.state, "Sibling")["texting"] == "approved"
        assert effective(home.state, "Sibling")["approvalPeriods"] == sibling
    # A disconnected child never saw off. Returning to approved must still
    # start fresh history for both the family and individual numbers.
    home = Household(json.loads(json.dumps(home.state)))
    home.admin("parent", "reset", dict(name="Young Kids"))
    after = effective(home.state, "Demo")["approvalPeriods"]
    assert before.keys() == after.keys() and all(before[n] != after[n] for n in before)
    assert effective(home.state, "Sibling")["approvalPeriods"] == sibling


def test_texting_requires_contacts_even_for_indirect_mode_changes(home):
    for invalid in ("allow", "", "RECEIVE", False, 1, {}, [], None):
        with pytest.raises(ValueError):
            home.admin("parent", "profile", dict(name="Young Kids", settings={"texting":invalid}))
        with pytest.raises(ValueError):
            home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={"texting":invalid}))
    home.admin("parent", "permissions", dict(user="editor", rights=["profiles", "manage"]))
    home.admin("parent", "profile", dict(name="Young Kids", settings={"texting":"off"}))
    for op, args in (
        ("reset", dict(name="Young Kids")),
        ("profile", dict(name="Young Kids", source="Teens", settings={})),
        ("preview", dict(name="Young Kids", settings={"texting":"approved"})),
        ("child", dict(name="Demo", profile="Teens")),
        ("child", dict(name="Demo", profile="Young Kids", overrides={"texting":"off"})),
    ):
        with pytest.raises(PermissionError):
            home.admin("editor", op, args)
    home.admin("editor", "profile", dict(name="Young Kids", settings={"weekday":50}))
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={"texting":"receive"}))
    with pytest.raises(PermissionError):
        home.admin("editor", "child", dict(name="Demo", profile="Young Kids", overrides={}))


def test_sms_permission_reports_are_strict_replaced_and_contact_scoped(home):
    from custom_components.kids_phone.policy import digest

    home.admin("parent", "permissions", dict(user="helper", rights=["unlock"]))
    device, key = token_hex(16), token_hex(32)
    home.state["devices"][device] = dict(child="Demo", confirmed=True, keyHash=digest(key))
    def status(user):
        return home.admin(user, "read", {})["devices"][device]["status"]

    roles = dict(home=False, sms=True)
    permissions = dict(smsRead=True, smsReceive=False, smsSend=True)
    home.phone(device, key, {"status": dict(roles, **permissions, smsBody="hidden")})
    assert status("parent") == dict(roles, **permissions)
    assert status("helper") == roles
    assert home.state["devices"][device]["status"] == dict(roles, **permissions)
    for invalid in (1, 0, "true", {}, [], None):
        home.phone(device, key, {"status": dict.fromkeys(permissions, invalid)})
        assert status("parent") == {}
    home.phone(device, key, {"status": permissions})
    home.phone(device, key, {"status": roles})
    assert status("parent") == roles


def test_app_stores_stay_blocked_in_kids_mode(home):
    from custom_components.kids_phone.policy import APP_STORES, eligible_package

    expected = {
        "com.android.vending",
        "com.sec.android.app.samsungapps",
        "com.amazon.venezia",
        "com.huawei.appmarket",
        "com.xiaomi.mipicks",
        "org.fdroid.fdroid",
    }
    assert APP_STORES == expected
    policy = effective(home.state, "Demo")
    for pkg in APP_STORES:
        assert not eligible_package(policy, pkg)
        for bad_mode in ("allow", "ask"):
            candidate = dict(policy, apps={pkg: bad_mode})
            with pytest.raises(ValueError, match="App stores stay blocked in Kids Mode"):
                validate(candidate)
            with pytest.raises(ValueError, match="App stores stay blocked in Kids Mode"):
                home.admin("parent", "profile", dict(name="Young Kids", settings={"apps": {pkg: bad_mode}}))
        for ok_mode in ("block", "hide", "install"):
            validate(dict(policy, apps={pkg: ok_mode}))
