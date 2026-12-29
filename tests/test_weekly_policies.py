import json
import secrets
from unittest.mock import patch

import pytest

from hosted.identity import dispatch, initialize
from hosted.phones import sync
from hosted.service import default_weekly_policies, validate_weekly_policies

ORIGIN = "https://familyphone.app"


def test_default_weekly_policies_and_validation():
    defaults = default_weekly_policies({"org.example.reader": "allow"})
    assert [p["id"] for p in defaults] == ["everyday", "school", "bedtime"]
    assert sum(1 for p in defaults if p["isDefault"]) == 1
    assert "org.example.reader" in defaults[0]["apps"]
    bedtime = defaults[2]
    assert bedtime["name"] == "Bedtime"
    assert any("clock" in pkg for pkg in bedtime["apps"])
    assert any("dialer" in pkg for pkg in bedtime["apps"])
    assert bedtime["windows"][0]["start"] == "20:30"
    assert bedtime["windows"][0]["end"] == "07:00"
    assert validate_weekly_policies(defaults) == defaults

    # Reject zero or multiple default policies.
    no_default = [dict(p, isDefault=False) for p in defaults]
    with pytest.raises(ValueError):
        validate_weekly_policies(no_default)
    two_defaults = [dict(p, isDefault=True) for p in defaults]
    with pytest.raises(ValueError):
        validate_weekly_policies(two_defaults)

    # Reject identical start/end window.
    bad_win = [dict(p) for p in defaults]
    bad_win[1] = dict(bad_win[1], windows=[{"days": [1], "start": "08:00", "end": "08:00"}])
    with pytest.raises(ValueError):
        validate_weekly_policies(bad_win)


def test_save_weekly_policies_and_phone_sync(tmp_path):
    db = tmp_path / "weekly.sqlite"
    initialize(db)
    now = 1800000000
    state, key = dispatch(db, "", {"op": "register", "name": "parent1", "phrase": secrets.token_urlsafe(18)}, now, [ORIGIN])
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Sam", "profile": "Older Kids"},
        now,
        [ORIGIN],
    )
    assert [p["name"] for p in state["weeklyPolicies"]["Sam"]] == ["Everyday", "School Hours", "Bedtime"]

    # Add a custom Weekend Fun policy and update Bedtime.
    updated = list(state["weeklyPolicies"]["Sam"])
    updated[0] = dict(updated[0], apps=["com.samsung.android.dialer", "org.example.study"])
    updated.append(
        {
            "id": "weekend",
            "name": "Weekend Fun",
            "color": "blue",
            "isDefault": False,
            "apps": ["com.samsung.android.dialer", "org.example.game"],
            "windows": [{"days": [0, 6], "start": "09:00", "end": "18:00"}],
        }
    )
    saved, _ = dispatch(
        db,
        key,
        {
            "op": "saveWeeklyPolicies",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Sam",
            "policies": updated,
        },
        now,
        [ORIGIN],
    )
    assert [p["id"] for p in saved["weeklyPolicies"]["Sam"]] == ["everyday", "school", "bedtime", "weekend"]
    assert saved["rules"]["Sam"]["apps"].get("org.example.study") == "allow"

    # Pair phone and confirm top-level weeklyPolicies is returned on sync.
    with patch("segno.make") as encode:
        saved, _ = dispatch(
            db,
            key,
            {"op": "pair", "period": saved["plan"]["id"], "revision": saved["revision"], "child": "Sam"},
            now,
            [ORIGIN],
        )
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    dev, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, dev, proof, {"ticket": ticket}, now)
    dispatch(
        db,
        key,
        {
            "op": "confirm",
            "period": saved["plan"]["id"],
            "revision": saved["revision"],
            "device": dev,
            "confirmation": pending["confirmation"],
        },
        now,
        [ORIGIN],
    )
    reply = sync(db, dev, proof, {}, now)
    assert "weeklyPolicies" in reply
    assert [p["id"] for p in reply["weeklyPolicies"]] == ["everyday", "school", "bedtime", "weekend"]

    # Adding an app to a non-default policy (e.g. School Hours currently in effect)
    # must bump revision, invalidate contactWait stamp, and deliver the new app on sync.
    initial_reply = sync(db, dev, proof, {"addressBook": True}, now)
    before_stamp = initial_reply["contactStamp"]
    before_rev = initial_reply["policy"]["revision"]
    assert sync(db, dev, proof, {"contactWait": before_stamp}, now) == {"changed": False}

    school_updated = [
        dict(p, apps=list(p["apps"]) + ["solutions.tvr.cardbox"]) if p["id"] == "school" else dict(p)
        for p in saved["weeklyPolicies"]["Sam"]
    ]
    saved2, _ = dispatch(
        db,
        key,
        {
            "op": "saveWeeklyPolicies",
            "period": saved["plan"]["id"],
            "revision": saved["revision"],
            "child": "Sam",
            "policies": school_updated,
        },
        now + 5,
        [ORIGIN],
    )
    assert saved2["revision"] > before_rev
    assert sync(db, dev, proof, {"contactWait": before_stamp}, now + 6) == {"changed": True}
    after_reply = sync(db, dev, proof, {}, now + 6)
    assert after_reply["policy"]["revision"] == saved2["revision"]
    school_wire = next(p for p in after_reply["weeklyPolicies"] if p["id"] == "school")
    assert "solutions.tvr.cardbox" in school_wire["apps"]
