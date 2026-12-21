"""Daily pause rules must be valid for the profile and each child's actual settings."""
from copy import deepcopy
import json
from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, effective, initial


PROFILE = "Young Kids"
WEEKDAY = {"days": [1, 2, 3, 4, 5], "start": "16:00", "end": "17:00"}
WEEKEND = dict(WEEKDAY, days=[6, 7])


@pytest.fixture
def home():
    h = Household(initial("parent"))
    for name in ("A", "B"):
        h.admin("parent", "child", dict(name=name, profile=PROFILE))
    return h


def test_replace_clear_and_inherit(home):
    assert all(not p["breaks"] for p in home.state["profiles"].values())
    pauses = [WEEKDAY, WEEKEND, dict(WEEKDAY, start="17:00", end="17:15")]
    home.admin("parent", "profile", dict(name=PROFILE, settings={"breaks": pauses}))
    assert effective(home.state, "A")["breaks"] == pauses
    for overrides, expected in (({"breaks": [WEEKEND]}, [WEEKEND]), ({"breaks": []}, []), ({}, pauses)):
        home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides=overrides))
        assert effective(home.state, "A")["breaks"] == expected
        assert effective(home.state, "B")["breaks"] == pauses
    home.admin("parent", "reset", {"name": PROFILE})
    assert effective(home.state, "A")["breaks"] == []


@pytest.mark.parametrize("bad", [
    {}, None, [None], [{"days": [1]}], [dict(WEEKDAY, unknown=True)],
    *[[dict(WEEKDAY, days=days)] for days in ([], [0], [8], [True], [2.0], [1, 1], [7, 6], "1", [None])],
    *[[dict(WEEKDAY, start=t)] for t in (None, 6, "6:00", "16:60", "24:00", "16:0０", "17:00", "18:00")],
    [WEEKDAY, dict(WEEKEND, days=[5, 7], start="16:59", end="17:30")],
    [dict(WEEKDAY, start="15:00", end="18:00"), WEEKDAY],
    [WEEKDAY, dict(WEEKDAY, start="16:01", end="16:59")],
])
def test_invalid_edits_are_rejected_before_mutation(home, bad):
    original = deepcopy(home.state)
    for op in ("profile", "preview"):
        with pytest.raises(ValueError):
            home.admin("parent", op, dict(name=PROFILE, settings={"breaks": bad}))
    with pytest.raises(ValueError):
        home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"breaks": bad}))
    assert home.state == original


def test_rule_count_limit(home):
    intervals = [dict(WEEKDAY, start=f"16:{i:02}", end=f"16:{i+1:02}") for i in range(15)]
    home.admin("parent", "profile", dict(name=PROFILE, settings={"breaks": intervals[:14]}))
    with pytest.raises(ValueError):
        home.admin("parent", "profile", dict(name=PROFILE, settings={"breaks": intervals}))
    assert effective(home.state, "B")["breaks"] == intervals[:14]


def test_profile_checks_each_affected_child_before_preview_or_save(home):
    home.admin("parent", "child", dict(name="B", profile=PROFILE, overrides={"end": "16:00"}))
    original = deepcopy(home.state)
    for op in ("profile", "preview"):
        with pytest.raises(ValueError):
            home.admin("parent", op, dict(name=PROFILE, settings={"weekdayStart": "16:30"}))
    assert home.state == original


@pytest.mark.parametrize("first_edit", ["family", "profile", "child"])
def test_legacy_wire_stays_identical_until_policy_edit(home, first_edit):
    for profile in home.state["profiles"].values():
        del profile["breaks"]
    wire = json.dumps(effective(home.state, "A"))
    revision = home.state["revision"]
    home = Household(json.loads(json.dumps(home.state)))
    home.admin("parent", "permissions", dict(user="helper", rights=["unlock"]))
    home.admin("parent", "read", {})
    preview = home.admin("parent", "preview", dict(name=PROFILE, settings={"breaks": [WEEKDAY]}))
    assert preview["profile"]["breaks"] == [WEEKDAY]
    assert json.dumps(effective(home.state, "A")) == wire
    args = {"family": {"numbers": []}, "profile": dict(name=PROFILE, settings={"breaks": [WEEKDAY]}),
            "child": dict(name="A", profile=PROFILE, overrides={"breaks": [WEEKDAY]})}
    home.admin("parent", first_edit, args[first_edit])
    assert home.state["revision"] == revision + 1
    assert all("breaks" in profile for profile in home.state["profiles"].values())
    assert effective(home.state, "A")["breaks"] == ([] if first_edit == "family" else [WEEKDAY])


def test_filtered_status_and_role_visibility(home):
    device, key = token_hex(16), token_hex(32)
    ticket = home.admin("parent", "pair", dict(child="A", hosts=["https://example.org"]))
    proof = home.phone(device, key, ticket)["confirmation"]

    def view(user="parent"):
        return home.admin(user, "read", {})["devices"][device]

    assert "breaksConfigured" not in view()
    home.admin("parent", "confirm", dict(device=device, confirmation=proof))
    assert view()["breaksConfigured"] is False
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"breaks": [WEEKDAY]}))
    assert view()["breaksConfigured"] is True
    for flag in (1, "true", None, True, False):
        reply = home.phone(device, key, {"status": {"scheduleBreaks": flag}})
        assert reply["policy"]["breaks"] == [WEEKDAY]
        if type(flag) is bool:
            assert view()["status"]["scheduleBreaks"] is flag
        else:
            assert "scheduleBreaks" not in view()["status"]
    for rights in (["profiles"], ["manage"], ["unlock"]):
        home.admin("parent", "permissions", dict(user="helper", rights=rights))
        assert "breaksConfigured" not in view("helper")
    home.admin("parent", "permissions", dict(user="helper", rights=["manage", "profiles"]))
    assert view("helper")["breaksConfigured"] is True


def test_school_permission_report_is_scoped_and_current(home):
    home.admin("parent","profile",dict(name=PROFILE,settings={
        "zones":["zone.school"],"school":{"zone":"zone.school"}}))
    device, key = token_hex(16), token_hex(32)
    ticket = home.admin("parent", "pair", dict(child="A", hosts=["https://example.org"]))
    proof = home.phone(device, key, ticket)["confirmation"]
    home.admin("parent","confirm",dict(device=device,confirmation=proof))
    home.admin("parent","permissions",dict(user="helper",rights=["unlock"]))
    def view(user="parent"):
        return home.admin(user,"read",{})["devices"][device]
    for flag in (True,False,1,"true",None):
        status=dict(revision=home.state["revision"],owner=True,schoolAccess=flag)
        home.phone(device,key,dict(status=status))
        assert view()["schoolConfigured"]
        if type(flag) is bool:
            assert view()["status"]["schoolAccess"] is flag
        else:
            assert "schoolAccess" not in view()["status"]
        assert "schoolConfigured" not in view("helper")
        assert "schoolAccess" not in view("helper")["status"]
    home.phone(device,key,dict(status=dict(status,schoolAccess=True,revision=0)))
    assert "schoolAccess" not in view()["status"]
    home.phone(device,key,dict(status=dict(status,schoolAccess=True)))
    home.state["devices"][device]["last"]=1
    assert "schoolAccess" not in view()["status"]
