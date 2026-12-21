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
