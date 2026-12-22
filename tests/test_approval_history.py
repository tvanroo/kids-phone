"""Uninterrupted grants are tracked where edits happen, even if no phone connects."""
import json

from custom_components.kids_phone.policy import Household, effective, initial

NUMBER = "+1" + "2025550100"


def test_offline_grants_and_overlapping_lists():
    h = Household(initial("parent"))
    h.admin("parent", "family", {"numbers": [NUMBER]})
    for name in ("First", "Second"):
        h.admin("parent", "child", {"name": name, "profile": "Young Kids"})
    original = {n: effective(h.state, n)["approvalPeriods"][NUMBER] for n in h.state["children"]}
    assert original["First"] != original["Second"]
    assert all(2**51 <= value < 2**52 for value in original.values())
    h.admin("parent", "child", {"name": "First", "profile": "Young Kids", "numbers": [NUMBER]})
    h.admin("parent", "family", {"numbers": []})
    assert effective(h.state, "Second")["approvalPeriods"] == {}
    h = Household(json.loads(json.dumps(h.state)))
    h.admin("parent", "family", {"numbers": [NUMBER]})
    h.admin("parent", "child", {"name": "First", "profile": "Young Kids", "numbers": []})
    h.admin("parent", "profile", {"name": "Young Kids", "settings": {"weekday": 45}})
    assert effective(h.state, "First")["approvalPeriods"][NUMBER] == original["First"]
    assert effective(h.state, "Second")["approvalPeriods"][NUMBER] != original["Second"]


def test_legacy_store_first_edit_starts_new_history():
    h = Household(initial("parent"))
    h.admin("parent", "child", {"name": "Demo", "profile": "Young Kids", "numbers": [NUMBER]})
    h.state.pop("approvalPeriods")
    before = effective(h.state, "Demo")
    assert "approvalPeriods" not in before
    h.admin("parent", "reset", {"name": "Young Kids"})
    after = effective(h.state, "Demo")
    assert after["revision"] == before["revision"] + 1
    assert after["approvalPeriods"][NUMBER] > before["revision"]


def test_everyday_off_breaks_history_even_when_phone_misses_both_edits():
    h=Household(initial("parent"))
    h.admin("parent","family",{"numbers":[NUMBER]})
    for child in ("First","Second"):
        h.admin("parent","child",dict(name=child,profile="Young Kids"))
    def edit(op,**args):
        h.admin("parent","studio",dict(op=op,expectedRevision=h.state["revision"],**args))
    def epoch(child):
        return effective(h.state,child)["approvalPeriods"][NUMBER]
    original=epoch("First")
    sibling=epoch("Second")
    edit("assign",child="First",rows={"everyday":{"messages":"1"}})
    assert epoch("First")==original
    edit("assign",child="First",rows={"everyday":{"messages":"2"}})
    h=Household(json.loads(json.dumps(h.state)))
    edit("assign",child="First",rows={"everyday":{"messages":"1"}})
    resumed=epoch("First")
    assert resumed!=original and epoch("Second")==sibling

    # A shared policy can be edited in place without changing assignment IDs.
    edit("policy",kind="messages",id="1",item=dict(name="Quiet",value="off"))
    edit("policy",kind="messages",id="1",item=dict(name="Quiet",value="approved"))
    assert epoch("First")!=resumed and epoch("Second")==sibling
    continuous=epoch("First")
    edit("assign",child="First",rows={})
    assert epoch("First")==continuous
