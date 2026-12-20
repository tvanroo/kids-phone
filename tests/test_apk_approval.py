"""Local APK approvals are device-scoped, revision-bound and short-lived."""
import json
import re
from secrets import token_hex

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


REQUIRED = {"manage","profiles","updates","devices"}
APP = "org.example.reader"
PROTECTED = ("com.android.settings", "com.android.vending", "com.google.android.gm",
             "io.homeassistant.companion.android", "io.homeassistant.companion.android.minimal",
             "org.example.vpn")


@pytest.fixture
def setup(monkeypatch):
    clock = [1800000000]
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: clock[0])
    h = Household(initial("parent"))
    apps = {pkg: "hide" for pkg in PROTECTED}
    apps.update({APP: "hide", "org.example.games": "allow", "org.example.hidden": "hide"})
    h.admin("parent","profile",dict(name="Young Kids",settings={"apps":apps,"vpn":"org.example.vpn"}))
    h.admin("parent","child",dict(name="Demo",profile="Young Kids",
                                 overrides={"apps":{"org.example.hidden":"block"}}))
    device, other, key = token_hex(16), token_hex(16), token_hex(32)
    for phone in (device,other):
        h.state["devices"][phone] = dict(child="Demo",confirmed=True,keyHash=digest(key))
    args = dict(device=device,package=APP,version=42,sha256=token_hex(32),signer=token_hex(32),
                expectedRevision=h.state["revision"])
    return h,clock,args,other,key


def test_one_approval_per_device_and_explicit_cancellation(setup):
    h, clock, args, other, key = setup
    device = args["device"]
    original = h.phone(device,key,{})["policy"]
    assert h.admin("parent","apk_approval",args) == {"ok":True}
    read = h.admin("parent","read",{})["devices"]
    grant = read[device]["apkApproval"]
    assert re.fullmatch("[a-f0-9]{32}",grant["id"])
    assert grant == dict(id=grant["id"],version=42,package=APP,sha256=args["sha256"],
                         signer=args["signer"],until=clock[0]+900,revision=original["revision"])
    assert "apkApproval" not in read[other]
    assert "apkApproval" not in h.phone(other,key,{})
    h = Household(json.loads(json.dumps(h.state)))
    h.state["devices"][device]["apkApproval"]["extra"] = "private"
    for version in (42,43):
        with pytest.raises(ValueError):
            h.admin("parent","apk_approval",dict(args,version=version))
    clock[0] += 899
    sync = h.phone(device,key,{})
    assert sync["policy"] == original and sync["apkApproval"] == grant
    cancel = dict(device=device,cancel=True,id=grant["id"],expectedRevision=original["revision"])
    h.admin("parent","apk_approval",cancel)
    assert h.state["events"][-1]["operation"] == "apk_cancel"
    assert "apkApproval" not in h.phone(device,key,{})
    h.admin("parent","apk_approval",dict(args,version=43))
    new = h.phone(device,key,{})["apkApproval"]
    assert new["version"] == 43 and new["id"] != grant["id"]
    clock[0] += 900
    assert "apkApproval" not in h.phone(device,key,{})
    assert "apkApproval" not in h.admin("parent","read",{})["devices"][device]


def test_all_rights_required_for_read_issue_and_cancel(setup):
    h, _, args, _, key = setup
    device = args["device"]
    h.admin("parent","apk_approval",args)
    cancel = dict(device=device,cancel=True,id=h.phone(device,key,{})["apkApproval"]["id"],expectedRevision=args["expectedRevision"])
    for missing in REQUIRED:
        h.admin("parent","permissions",dict(user="helper",rights=sorted(REQUIRED-{missing})))
        assert "apkApproval" not in h.admin("helper","read",{})["devices"][device]
        for payload in (args,cancel):
            with pytest.raises(PermissionError):
                h.admin("helper","apk_approval",payload)
    h.admin("parent","permissions",dict(user="helper",rights=sorted(REQUIRED)))
    assert "apkApproval" in h.admin("helper","read",{})["devices"][device]
    h.admin("helper","apk_approval",cancel)
    h.admin("helper","apk_approval",args)
    h.admin("parent","permissions",dict(user="helper",rights=["manage"]))
    h.admin("parent","permissions",dict(user="helper",rights=sorted(REQUIRED)))
    assert "apkApproval" not in h.phone(device,key,{})


def test_policy_changes_and_revocation_cancel(setup):
    h, _, args, _, key = setup
    device = args["device"]
    h.admin("parent","apk_approval",args)
    h.admin("parent","family",dict(numbers=[]))
    assert "apkApproval" not in h.phone(device,key,{})
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",args)
    h.admin("parent","apk_approval",dict(args,expectedRevision=h.state["revision"]))
    h.admin("parent","revoke",dict(device=device))
    with pytest.raises(KeyError):
        h.phone(device,key,{})
    assert args["sha256"] not in json.dumps(h.state)


def test_eligibility_and_strict_types(setup):
    h, _, args, _, _ = setup
    for field, values in {
        "version":(0, -1, True, 3.5, 2**53, "42"),
        "sha256":("A"*64, "0"*63, "g"*64, None),
        "signer":(False, "0"*65, "f"*63, "A"*64),
        "expectedRevision":(0, float(args["expectedRevision"])),
        "package":(*PROTECTED, "org.kidsphone.agent", "org.example.games",
                   "org.example.hidden", "org.example.unconfigured"),
        "url":("https://example.org",),
        "cancel":(False, True, 1),
    }.items():
        for value in values:
            with pytest.raises(ValueError):
                h.admin("parent","apk_approval",dict(args,**{field:value}))
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",{k:v for k,v in args.items() if k!="expectedRevision"})
    h.state["devices"][args["device"]]["confirmed"] = False
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",args)

def test_stale_cancellation_cannot_remove_a_replacement_at_same_revision(setup):
    h, clock, args, _, key = setup
    device = args["device"]
    h.admin("parent","apk_approval",args)
    first = h.phone(device,key,{})["apkApproval"]
    cancel = dict(device=device,cancel=True,expectedRevision=args["expectedRevision"])
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",cancel)
    cancel["id"] = first["id"]
    h.admin("parent","apk_approval",cancel)
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",cancel)
    h.admin("parent","apk_approval",args)
    second = h.phone(device,key,{})["apkApproval"]
    assert second == dict(first,id=second["id"])
    assert first["id"] != second["id"]
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",cancel)
    assert h.phone(device,key,{})["apkApproval"] == second
    clock[0] += 900
    with pytest.raises(ValueError):
        h.admin("parent","apk_approval",dict(cancel,id=second["id"]))
