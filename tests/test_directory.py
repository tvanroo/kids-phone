from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, initial, digest


@pytest.fixture
def home():
    h = Household(initial("parent"))
    h.state["permissions"]["other"] = ["profiles"]
    h.credentials = {}
    for child in ["First", "Second"]:
        h.admin("parent", "child", dict(name=child, profile="Young Kids"))
        device, key = token_hex(16), token_hex(32)
        h.credentials[child] = device, key
        h.state["devices"][device] = dict(child=child, keyHash=digest(key), confirmed=True)
    return h


def sync(h, child="First", **args):
    return h.phone(*h.credentials[child], dict(addressBook=True, **args))


def edit(h, **args):
    return h.admin("parent", "directory", dict(expectedRevision=h.state["revision"], **args))


person = dict(name="Sample", number="+1"+"2025550199", address="Sample Street")


def test_request_and_promotion(home):
    h = home
    for _ in range(2):
        result = sync(h, suggestContact=dict(person, child="Second", family=True))
        assert result["addressBook"] == [dict(person, pending=True)]
        assert result["policy"]["numbers"] == []
    assert not sync(h, "Second")["addressBook"]
    assert "suggestions" not in h.admin("other", "read", {})
    with pytest.raises(PermissionError):
        h.admin("other", "directory", dict(action="group", name="Test"))
    rid, = h.state["suggestions"]
    with pytest.raises(ValueError):
        edit(h, action="save", child="Second", request=rid, family=True, **person)
    edit(h, action="save", child="First", request=rid, family=False, groups=["Friends"], **person)
    assert sync(h)["addressBook"] == [person]
    assert not sync(h, "Second")["addressBook"]
    epoch = sync(h)["policy"]["approvalPeriods"]
    entry, = h.state["directory"]["entries"]
    edit(h, action="save", child="First", id=entry["id"], family=True, groups=["Friends"], **person)
    assert sync(h)["policy"]["approvalPeriods"] == epoch
    assert sync(h, "Second")["addressBook"] == [person]
    edit(h, action="group", name="Team")
    edit(h, action="save", child="Second", id=entry["id"], family=True, groups=["Team"], **person)
    assert h.state["directory"]["entries"][0]["memberships"] == {"First":["Friends"], "Second":["Team"]}
    edit(h, action="remove", child="First", id=entry["id"])
    assert not sync(h, "Second")["addressBook"]
    assert not sync(h)["policy"]["numbers"]


def test_decline_and_stale_edit(home):
    sync(home, suggestContact=person)
    rid, = home.state["suggestions"]
    edit(home, action="decline", request=rid)
    assert sync(home)["addressBook"] == []
    with pytest.raises(ValueError):
        home.admin("parent", "directory", dict(action="group", name="Club", expectedRevision=0))
    edit(home, action="save", family=True, child="First", **person)
    with pytest.raises(ValueError):
        edit(home, action="save", family=False, child="First", **person)
    home.admin("parent", "family", dict(numbers=[]))
    assert home.state["directory"]["entries"] == []
    assert "addressBook" not in home.phone(*home.credentials["First"], {})


def test_bad_draft_does_not_block_sync_or_legacy_contact_annotation(home):
    assert sync(home, suggestContact={"number":"wrong"})["addressBook"] == []
    number = person["number"]
    home.admin("parent", "family", dict(numbers=[number]))
    periods = sync(home)["policy"]["approvalPeriods"]
    edit(home, action="save", child="First", family=True, existing=True, **person)
    assert sync(home)["policy"]["approvalPeriods"] == periods
    assert sync(home, "Second")["addressBook"] == [person]


def rules():
    base = dict(days="daily", start="", end="", zone="", send="all", receive="all", name="Everyday")
    return [dict(base, name="Class", days="weekdays", start="08:00", end="15:00",
                 send=dict(groups=["Parents"], numbers=[]),
                 receive=dict(groups=["Friends"], numbers=[])), base]


def plan(h, **args):
    h.admin("parent", "text_plan", dict(child="First", expectedRevision=h.state["revision"], **args))


def test_per_child_plan_preserves_periods_and_closes_legacy_wire(home):
    edit(home, action="save", child="First", family=True, groups=["Friends"], **person)
    epochs = sync(home)["policy"]["approvalPeriods"]
    plan(home, rules=rules())
    wire = sync(home)["policy"]
    assert wire["numbers"] == [] and wire["approvalPeriods"] == {}
    assert wire["textPlan"]["periods"] == epochs
    assert wire["textPlan"]["members"][person["number"]] == ["Friends"]
    assert not wire["requests"]["contact"]["enabled"]
    assert "textPlan" not in sync(home, "Second")["policy"]
    assert home.phone(*home.credentials["First"], {})["policy"]["numbers"] == []
    plan(home, index=1, minutes=15)
    assert sync(home)["policy"]["textPlan"]["override"]["index"] == 1
    plan(home, minutes=0)
    assert "override" not in sync(home)["policy"]["textPlan"]


def test_plan_validation_and_permissions(home):
    for invalid in [[], rules()[::-1], rules()[:1], rules()+rules(),
                    [dict(rules()[0],zone="zone.unapproved"),rules()[1]],
                    [dict(rules()[0],send=dict(numbers=[person["number"]],groups=[])),rules()[1]]]:
        with pytest.raises(ValueError):
            plan(home, rules=invalid)
    with pytest.raises(PermissionError):
        home.admin("other","text_plan",dict(child="First",rules=rules(),expectedRevision=home.state["revision"]))
    assert "textPlan" not in home.admin("other","read",{})["children"]["First"]


def test_individual_choices_retire_with_number(home):
    edit(home, action="save", child="First", family=False, **person)
    r = rules()
    r[0]["send"]["numbers"] = [person["number"]]
    plan(home, rules=r)
    edit(home, action="remove", child="First", id=home.state["directory"]["entries"][0]["id"])
    edit(home, action="save", child="First", family=False, **person)
    assert sync(home)["policy"]["textPlan"]["rules"][0]["send"]["numbers"] == []


def test_text_boundary_scoped_to_configured_zones(home):
    from types import SimpleNamespace
    from custom_components.kids_phone.policy import attach_boundary
    home.admin("parent", "profile", dict(name="Young Kids", settings={"zones":["zone.campus"]}))
    r = rules()
    r[0]["zone"] = "zone.campus"
    plan(home, rules=r)
    result = sync(home)
    attach_boundary(result, lambda zone: SimpleNamespace(state="0", attributes=dict(latitude=1, longitude=2, radius=50)))
    assert set(result["textBoundaries"]) == {"zone.campus"}
    assert "textPlan" not in home.admin("parent","read",{},can_read_zone=lambda _:False)["children"]["First"]
    home.admin("parent", "profile", dict(name="Young Kids", settings={"zones":[]}))
    result = sync(home)
    attach_boundary(result, lambda _: pytest.fail("removed zone queried"))
    assert result["textBoundaries"] == {}


def test_home_country_is_shared_static_and_does_not_rewrite_numbers(home):
    edit(home, action="save", child="First", family=True, country="US", **person)
    assert home.admin("parent", "read", {})["directory"]["country"] == "US"
    with pytest.raises(PermissionError):
        home.admin("other", "directory", dict(action="country", country="GB",
                                               expectedRevision=home.state["revision"]))
    for invalid in ["ZZ", "us", 1, None]:
        with pytest.raises(ValueError):
            edit(home, action="country", country=invalid)
    edit(home, action="country", country="GB")
    assert home.admin("parent", "read", {})["directory"]["country"] == "GB"
    assert sync(home, "Second")["policy"]["numbers"] == [person["number"]]


def test_receipt_survives_removal_and_is_private_to_phone(home):
    token = token_hex(16)
    draft = dict(suggestContact=person, contactSubmission=token)
    assert sync(home, **draft)["contactReceipt"] == token
    rid, = home.state["suggestions"]
    edit(home, action="save", child="First", request=rid, family=False, groups=[], **person)
    entry, = home.state["directory"]["entries"]
    edit(home, action="remove", child="First", id=entry["id"])
    retry = sync(home, **draft)
    assert retry["contactReceipt"] == token and not retry["addressBook"]
    assert not retry["policy"]["numbers"] and not home.state["suggestions"]
    assert token not in str(home.admin("parent", "read", {}))
    assert sync(home, "Second", **draft)["addressBook"] == [dict(person, pending=True)]


def test_receipt_requires_accepted_draft(home):
    for bad in [None, [], "bad", "A"*32]:
        result = sync(home, suggestContact=person, contactSubmission=bad)
        assert "contactReceipt" not in result and not result["addressBook"]
    token = token_hex(16)
    assert "contactReceipt" not in sync(home, suggestContact={}, contactSubmission=token)
    for i in range(20):
        sync(home, suggestContact=dict(person, number="+1"+"20255501%02d"%i))
    draft = dict(suggestContact=person, contactSubmission=token)
    assert "contactReceipt" not in sync(home, **draft)
    edit(home, action="decline", request=next(iter(home.state["suggestions"])))
    assert sync(home, **draft)["contactReceipt"] == token


def test_receipts_are_bounded_and_scoped_to_device(home):
    device, _ = home.credentials["First"]
    for i in range(33):
        token = f"{i:032x}"
        assert sync(home, suggestContact=person, contactSubmission=token)["contactReceipt"] == token
    assert home.state["devices"][device]["contactReceipts"] == [f"{i:032x}" for i in range(1, 33)]
    rid, = home.state["suggestions"]
    edit(home, action="decline", request=rid)
    second, key = token_hex(16), token_hex(32)
    home.state["devices"][second] = dict(child="First", keyHash=digest(key), confirmed=True)
    result = home.phone(second, key, dict(addressBook=True, suggestContact=person, contactSubmission=token))
    assert result["addressBook"] == [dict(person, pending=True)]
