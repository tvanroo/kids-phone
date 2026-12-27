"""Device observations are restricted to configured apps and authorized parents."""
from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


@pytest.fixture
def phone():
    home = Household(initial("parent"))
    home.admin("parent", "profile", dict(name="Young Kids", settings={
        "apps": {"org.example.reader": "allow", "org.example.music": "allow"}}))
    home.admin("parent", "child", dict(name="Demo", profile="Young Kids", overrides={
        "apps": {"org.example.music": "block", "org.example.notes": "hide"}}))
    device, key = token_hex(16), token_hex(32)
    home.state["devices"][device] = dict(child="Demo", confirmed=True, keyHash=digest(key))

    def sync(apps, **status):
        status.setdefault("revision", home.state["revision"])
        return home.phone(device, key, {"status": dict(status, apps=apps)})

    def read(user="parent"):
        return home.admin(user, "read", {})["devices"][device]

    return home, device, sync, read


def test_report_requires_both_permissions(phone):
    home, device, sync, read = phone
    sync({"org.example.music": "suspended", "org.example.notes": "hidden",
          "org.example.reader": "missing", "org.private.unconfigured": "allowed"}, owner=True)
    assert "org.private.unconfigured" not in home.state["devices"][device]["status"]["apps"]
    for rights in (["manage"], ["profiles"], ["devices"], ["location", "unlock"]):
        home.admin("parent", "permissions", dict(user="helper", rights=rights))
        limited = read("helper")
        assert "apps" not in limited["status"]
        assert "requestedApps" not in limited
        assert limited["status"]["owner"] is True
    home.admin("parent", "permissions", dict(user="helper", rights=["manage","profiles"]))
    full = read("helper")
    assert full["requestedApps"] == {
        "org.example.reader": "allow", "org.example.music": "block", "org.example.notes": "hide"}
    assert full["status"]["apps"] == {
        "org.example.reader": "missing", "org.example.music": "suspended", "org.example.notes": "hidden"}


def test_revision_change_hides_old_report_until_current_sync(phone):
    home, _, sync, read = phone
    revision = home.state["revision"]
    report = {"org.example.reader": "allowed"}
    sync(report)
    assert read()["status"]["apps"] == report
    home.admin("parent", "profile", dict(name="Young Kids", settings={"apps":{"org.example.reader":"hide"}}))
    assert read()["requestedApps"]["org.example.reader"] == "hide"
    assert "apps" not in read()["status"]
    for bad in (revision, True, str(revision+1), None):
        sync(report, revision=bad)
        assert "apps" not in read()["status"]
    sync({"org.example.reader": "hidden"})
    assert read()["status"]["apps"] == {"org.example.reader": "hidden"}


def test_invalid_observations_are_omitted(phone):
    _, _, sync, read = phone
    for value in (None, [], "unexpected", {"org.example.music": ["suspended"]},
                  {"org.example.notes": "invalid"}, {"org.other.package": "allowed"}):
        sync(value)
        assert "apps" not in read()["status"]


def test_report_limit_is_based_on_sorted_configured_packages(phone):
    home, _, sync, read = phone
    names = [f"org.example.app{i:02d}" for i in range(42)]
    home.admin("parent", "profile", dict(name="Young Kids",
               settings={"apps": {name:"allow" for name in reversed(names)}}))
    states = ("missing", "protected", "suspended", "external", "failed", "parent",
              "limited", "hidden", "allowed", "paused", "unprepared")
    sync({name: states[i % len(states)] for i,name in reversed(list(enumerate(names)))})
    assert list(read()["status"]["apps"]) == names[:40]
    assert set(read()["status"]["apps"].values()) == set(states)
    sync({names[-1]:"allowed"})
    assert "apps" not in read()["status"]


def test_bound_package_names(phone):
    home, _, _, _ = phone
    for name in ("org."+"a"*252, "org.äbc"):
        with pytest.raises(ValueError):
            home.admin("parent","preview",dict(name="Young Kids",settings={"apps":{name:"hide"}}))
    valid="org."+"a"*251
    home.admin("parent","preview",dict(name="Young Kids",settings={"apps":{valid:"hide"}}))


def test_guard_booleans_are_strict_on_sync_and_read(phone):
    home, device, sync, read = phone
    values = dict(managed=True, parent=False, exactAlarms=True, lockInterrupted=False, activityGuard=False, systemGuard=True, dialerReady=False, phoneStateAccess=True)
    sync({}, **values)
    assert {k:read()["status"][k] for k in values} == values
    for invalid in (0, 1, -1, "true", None, [], {}):
        sync({}, **dict.fromkeys(values,invalid))
        status = home.state["devices"][device]["status"]
        assert not values.keys() & status.keys()
        status.update(dict.fromkeys(values,invalid))
        assert not values.keys() & read()["status"].keys()
    sync({})
    assert not values.keys() & read()["status"].keys()


def test_reserved_observation_preserves_requested_allow(phone):
    home, _, sync, read = phone
    package = "com.android.settings"
    home.admin("parent","profile",dict(name="Young Kids",settings={"apps":{package:"allow"}}))
    sync({package:"reserved", "org.example.unlisted":"reserved"})
    assert read()["requestedApps"][package] == "allow"
    assert read()["status"]["apps"] == {package:"reserved"}


def test_network_report_and_child_override(phone):
    home, _, sync, read = phone
    sync({}, owner=True, dns=True, vpn=False, vpnConfigured=False, networkJournal=True, networkSetupMatches=False)
    assert read()["vpnRequested"] is False
    assert read()["status"]["networkJournal"] is True
    assert read()["status"]["networkSetupMatches"] is False
    assert read()["status"]["vpnConfigured"] is False
    home.admin("parent","child",dict(name="Demo",profile="Young Kids",overrides={"vpn":"org.example.filter"}))
    assert read()["vpnRequested"] is True
    home.admin("parent","permissions",dict(user="helper",rights=["devices"]))
    assert "vpnRequested" not in read("helper")
    sync({}, owner=True, vpnConfigured="yes", networkJournal=1, networkSetupMatches=0)
    assert "networkSetupMatches" not in read()["status"]
    assert "networkJournal" not in read()["status"]
    assert "vpnConfigured" not in read()["status"]

def test_ahead_report_blocks_delivery_even_after_revision_catches_up(phone):
    home, device, sync, read = phone
    revision = home.state["revision"]
    assert sync({}, revision=revision+1) == {"restoreHold":True}
    assert read()["rollbackDetected"] and read()["status"] == {"revision":revision+1}
    for _ in range(2):
        home.admin("parent", "family", {"numbers":[]})
    assert sync({"org.example.reader":"allowed"}) == {"restoreHold":True}
    assert read()["rollbackDetected"] and "apps" not in read()["status"]
