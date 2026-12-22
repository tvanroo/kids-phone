"""Self-hosted shared policies through the same household commands used by HA."""
from copy import deepcopy
from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, initial, digest, STUDIO_RIGHTS


@pytest.fixture
def home():
    h = Household(initial("parent"))
    h.credentials = {}
    for child in ("First", "Second"):
        h.admin("parent", "child", dict(name=child, profile="Young Kids"))
        device, proof = token_hex(16), token_hex(32)
        h.state["devices"][device] = dict(child=child, confirmed=True, keyHash=digest(proof))
        h.credentials[child] = device, proof
    return h


def write(home, op, **args):
    before = home.state["revision"]
    home.admin("parent", "studio", dict(expectedRevision=before, op=op, **args))
    assert home.state["revision"] == before + 1
    assert home.state["events"][-1]["operation"] == "studio"


def sync(home, child="First", **body):
    return home.phone(*home.credentials[child], dict(addressBook=True, **body))


@pytest.mark.parametrize("missing", sorted(STUDIO_RIGHTS))
def test_permissions(home, missing):
    home.state["permissions"]["partial"] = list(STUDIO_RIGHTS - {missing})
    read = home.admin("partial", "read", {})
    assert not {"studio", "catalog", "controls", "studioReports"} & read.keys()
    with pytest.raises(PermissionError):
        home.admin("partial", "studio", dict(op="assign", expectedRevision=home.state["revision"],
                                              child="First", rows={"everyday":{"messages":"2"}}))
    assert "studio" not in home.state


def test_opt_in_revision_isolation_and_reports(home):
    before = deepcopy(home.state)
    view = home.admin("parent", "read", {})
    assert view["studio"]["assignments"] == {} and len(view["controls"]) == 10
    assert before == home.state and "studio" not in sync(home)
    for revision in (None, home.state["revision"]-1, float(home.state["revision"])):
        with pytest.raises(ValueError):
            home.admin("parent", "studio", dict(op="assign", child="First", rows={}, expectedRevision=revision))
    write(home, "period", item=dict(name="School", start="08:00", end="16:00", priority=10, days=[1]))
    period, = home.state["studio"]["periods"]
    rows = {"everyday":dict(messages="0", optional="1", calendars="1", settings="0",
                            required="0", background="1", contacts="0"), period:dict(messages="2")}
    write(home, "assign", child="First", rows=rows)
    revision = home.state["revision"]
    plan = sync(home, child="First")["studio"]
    assert plan["rows"] == rows and set(plan["policies"]["messages"]) == {"0","2"}
    assert sync(home, child="Second").get("studio") is None
    pkg = "com.apple.android.music"
    assert plan["appNames"][pkg] == "Apple Music"
    sync(home, studioStatus=dict(revision=revision, period="School",
                                 apps={pkg:"requested","org.example.other":"installed"}))
    device, _ = home.credentials["First"]
    report = home.admin("parent", "read", {})["studioReports"]
    assert report == {device:dict(revision=revision, period="School", apps={pkg:"requested"})}
    with pytest.raises(ValueError):
        write(home, "policy", kind="messages", id="0", remove=True)
    write(home, "period", id=period, remove=True)
    assert not home.admin("parent", "read", {})["studioReports"]
    assert period not in sync(home)["studio"]["rows"]
    write(home, "assign", child="First", rows={})
    assert sync(home).get("studio") is None


def test_shared_membership_and_removal(home):
    number = "+1" + "2025550102"
    home.admin("parent", "directory", dict(expectedRevision=home.state["revision"], action="save",
               child="First", family=True, name="Sample", number=number, groups=["Friends"]))
    entry = home.state["directory"]["entries"][0]["id"]
    for child in ("First","Second"):
        write(home, "assign", child=child, rows={"everyday":dict(contacts="0")})
    write(home, "groups", child="Second", id=entry, groups=["School"])
    assert set(sync(home)["studio"]["tags"][number]) == {"family","Friends"}
    assert set(sync(home, "Second")["studio"]["tags"][number]) == {"family","School"}
    home.admin("parent", "family", dict(numbers=[]))
    assert number not in sync(home)["studio"]["tags"]
    home.admin("parent", "family", dict(numbers=[number]))
    assert sync(home)["studio"]["tags"][number] == ["family"]


def test_builtin_audiences_do_not_mix_group_and_account_authority(home):
    from custom_components.kids_phone.studio import compile_child
    number="+1"+"2025550108"
    home.admin("parent","directory",dict(expectedRevision=home.state["revision"],action="save",
        child="First",family=False,name="Sample",number=number,groups=["Parents"]))
    write(home,"assign",child="First",rows={"everyday":{"contacts":"2"}})
    assert set(sync(home)["studio"]["tags"][number])=={"Parents","parents"}
    hosted=compile_child(home.state,"First",parent_group=False)
    assert hosted["tags"][number]==["Parents"]
    for name in ("all","family"):
        with pytest.raises(ValueError):
            home.admin("parent","directory",dict(expectedRevision=home.state["revision"],action="group",name=name))
    home.state["directory"]["entries"][0]["memberships"]["First"]=["family"]
    assert sync(home)["studio"]["tags"][number]==[]
    assert number not in (sync(home,"Second").get("studio") or {}).get("tags",{})


def test_android_observations_expire_independently_of_heartbeat(home, monkeypatch):
    write(home, "assign", child="First", rows={"everyday":dict(required="1",background="1",optional="1")})
    revision = home.state["revision"]
    device, _ = home.credentials["First"]
    companion = "io.homeassistant.companion.android"
    classroom = "com.google.android.apps.classroom"
    music = "com.apple.android.music"
    apps = {companion:"locationGranted", classroom:"installed", music:"paused"}

    def report(checks):
        sync(home, studioStatus=dict(revision=revision, period="Everyday", apps=apps, checks=checks))
        return home.admin("parent", "read", {})["studioReports"][device].get("checks", {})

    checks = {companion:"controlMissing", classroom:"removalBlocked", music:"notSuspended"}
    assert report({**checks, "org.example.other":"both"}) == checks
    assert report({companion:[], classroom:"both", music:"controlOnly"}) == {}
    assert report({str(n):"both" for n in range(41)}) == {}
    assert report(checks) == checks
    observed = home.state["devices"][device]["studioObserved"]
    monkeypatch.setattr("time.time", lambda: observed+900)
    sync(home)
    assert home.state["devices"][device]["last"] == observed+900
    assert not home.admin("parent", "read", {})["studioReports"]
    assert report(checks) == checks
