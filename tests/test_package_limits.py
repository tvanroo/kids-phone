"""Daily foreground limits apply independently of launch permission and shared time."""
from copy import deepcopy
import json

import pytest

from custom_components.kids_phone.policy import Household, effective, initial

PROFILE = "Young Kids"
APP = "org.example.reader"
OTHER = "org.example.music"


@pytest.fixture
def home():
    h = Household(initial("parent"))
    for child in ("A", "B"):
        h.admin("parent", "child", dict(name=child, profile=PROFILE))
    return h


def test_child_merge_reset_and_independent_access(home):
    limits = {APP: 19, OTHER: 45}
    home.admin("parent", "profile", dict(name=PROFILE, settings={"appMinutes": limits}))
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": {APP: 0}}))
    a = effective(home.state, "A")
    assert a["appMinutes"] == {APP: 0, OTHER: 45}
    assert APP not in a["apps"]
    assert effective(home.state, "B")["appMinutes"] == limits
    home.admin("parent", "profile", dict(name=PROFILE, settings={"appMinutes": {APP: 2}}))
    assert effective(home.state, "A")["appMinutes"] == {APP: 0}
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={}))
    assert effective(home.state, "A")["appMinutes"] == {APP: 2}
    home.admin("parent", "reset", dict(name=PROFILE))
    assert not effective(home.state, "A")["appMinutes"]


@pytest.mark.parametrize("bad", [
    None, [], {APP: False}, {APP: -1}, {APP: 1441}, {APP: 1.5}, {APP: "5"},
    {"single": 10}, {"org.kidsphone.agent": 5}, {"org.test\n": 10}, {"org.tést": 7},
])
def test_limits_rejected_without_mutation(home, bad):
    snapshot = deepcopy(home.state)
    for op in ("profile", "preview"):
        with pytest.raises(ValueError):
            home.admin("parent", op, dict(name=PROFILE, settings={"appMinutes": bad}))
    with pytest.raises(ValueError):
        home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": bad}))
    assert home.state == snapshot


def test_combined_limit_and_rights(home):
    full = {f"org.example.app{i}":1440 for i in range(200)}
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": {APP: 2}}))
    for op in ("preview", "profile"):
        with pytest.raises(ValueError):
            home.admin("parent", op, dict(name=PROFILE, settings={"appMinutes": full}))
    home.admin("parent", "permissions", dict(user="guest", rights=["manage"]))
    with pytest.raises(PermissionError):
        home.admin("guest", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": {}}))
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={}))
    home.admin("parent", "profile", dict(name=PROFILE, settings={"appMinutes": full}))
    assert len(effective(home.state, "A")["appMinutes"]) == 200


def test_upgrade_keeps_cached_policy_bytes_until_revision_changes(home):
    for profile in home.state["profiles"].values():
        profile.pop("appMinutes")
    before = json.dumps(effective(home.state, "A"))
    home.admin("parent", "preview", dict(name=PROFILE, settings={"appMinutes": {APP: 15}}))
    assert json.dumps(effective(home.state, "A")) == before
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": {APP: 10}}))
    assert effective(home.state, "A")["appMinutes"] == {APP: 10}
    assert effective(home.state, "B")["appMinutes"] == {}


def test_profile_editor_sees_compatibility_but_limited_guardian_cannot_read_rules(home):
    home.admin("parent", "child", dict(name="A", profile=PROFILE, overrides={"appMinutes": {APP: 5}}))
    home.admin("parent", "permissions", dict(user="editor", rights=["profiles"]))
    home.admin("parent", "permissions", dict(user="helper", rights=["unlock"]))
    home.state["devices"]["sample"] = dict(confirmed=True, child="A", status={"appMinutes": 1})
    editor = home.admin("editor", "read", {})["devices"]["sample"]
    assert editor["appMinutesConfigured"] and "appMinutes" not in editor["status"]
    assert APP not in json.dumps(home.admin("helper", "read", {}))
    home.state["devices"]["sample"]["status"]["appMinutes"] = True
    assert home.admin("editor", "read", {})["devices"]["sample"]["status"]["appMinutes"] is True
