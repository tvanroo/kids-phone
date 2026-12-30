from contextlib import closing
from datetime import datetime, timezone
import json
import secrets
import sqlite3
from unittest.mock import patch

import pytest

from hosted import locations
from hosted.identity import dispatch, initialize
from hosted.phones import sync

ORIGIN = "https://familyphone.app"
SCHOOL_LAT = 47.6612
SCHOOL_LON = -122.3421
# ~1.0 km north of school (~0.009 deg latitude)
AWAY_LAT = 47.6702
AWAY_LON = -122.3421
# ~290 m north of school (inside 250 m + 125 m accuracy buffer when acc=125 m, outside when acc=10 m)
EDGE_LAT = 47.66381
EDGE_LON = -122.3421


def _ts(year, month, day, hour, minute, tz=timezone.utc):
    return int(datetime(year, month, day, hour, minute, tzinfo=tz).timestamp())


def _setup_household(tmp_path, tz_name="UTC"):
    db = tmp_path / "school.sqlite"
    initialize(db)
    # Wednesday 2026-12-30 08:00 UTC
    t0 = _ts(2026, 12, 30, 8, 0)
    phrase = secrets.token_urlsafe(18)
    state, key = dispatch(
        db,
        "",
        {"op": "register", "name": "parent1", "phrase": phrase},
        t0,
        [ORIGIN],
    )
    if tz_name:
        state, _ = dispatch(
            db,
            key,
            {
                "op": "preferences",
                "period": state["plan"]["id"],
                "revision": state["revision"],
                "timezone": tz_name,
            },
            t0,
            [ORIGIN],
        )
    state, _ = dispatch(
        db,
        key,
        {
            "op": "child",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "name": "Noah",
            "profile": "Older Kids",
        },
        t0,
        [ORIGIN],
    )
    with patch("segno.make"):
        pair_state, _ = dispatch(
            db,
            key,
            {
                "op": "pair",
                "period": state["plan"]["id"],
                "revision": state["revision"],
                "child": "Noah",
            },
            t0,
            [ORIGIN],
        )
    ticket = json.loads(pair_state["action"]["payload"])["ticket"]
    device = secrets.token_hex(16)
    proof = secrets.token_hex(32)
    pending = sync(db, device, proof, {"ticket": ticket}, t0)
    state, _ = dispatch(
        db,
        key,
        {
            "op": "confirm",
            "period": pair_state["plan"]["id"],
            "revision": pair_state["revision"],
            "device": device,
            "confirmation": pending["confirmation"],
        },
        t0,
        [ORIGIN],
    )
    return db, key, phrase, device, proof, state


def _relogin(db, phrase, now):
    return dispatch(db, "", {"op": "login", "name": "parent1", "phrase": phrase}, now, [ORIGIN])[1]


def _set_zone(db, key, state, now, **overrides):
    payload = {
        "op": "setSchoolZone",
        "period": state["plan"]["id"],
        "revision": state["revision"],
        "child": "Noah",
        "enabled": True,
        "label": "Lincoln High School",
        "lat": SCHOOL_LAT,
        "lon": SCHOOL_LON,
        "radiusMeters": 250,
        "graceMinutes": 10,
    }
    payload.update(overrides)
    out, _ = dispatch(db, key, payload, now, [ORIGIN])
    return out


def _read(db, key, now):
    return dispatch(db, key, {"op": "read"}, now, [ORIGIN])[0]


def test_set_school_zone_validation_and_roles(tmp_path):
    db, key, _phrase, _dev, _proof, state = _setup_household(tmp_path)
    now = _ts(2026, 12, 30, 9, 0)

    # Reject out-of-range radius, grace, and non-finite/invalid coordinates.
    for bad in (
        {"radiusMeters": 50},
        {"radiusMeters": 2500},
        {"graceMinutes": -1},
        {"graceMinutes": 61},
        {"label": "x" * 65},
        {"lat": 95.0},
        {"lon": -185.0},
        {"lat": 0.0, "lon": 0.0},
        {"enabled": "yes"},
    ):
        with pytest.raises(ValueError):
            _set_zone(db, key, state, now, **bad)

    saved = _set_zone(db, key, state, now)
    assert saved["schoolZones"]["Noah"] == {
        "enabled": True,
        "label": "Lincoln High School",
        "lat": SCHOOL_LAT,
        "lon": SCHOOL_LON,
        "radiusMeters": 250,
        "graceMinutes": 10,
    }

    # Invite co-parent (allowed) and viewer (denied).
    inv, _ = dispatch(
        db,
        key,
        {"op": "invite", "period": saved["plan"]["id"], "name": "coparent1", "role": "parent"},
        now,
        [ORIGIN],
    )
    _, co_key = dispatch(
        db,
        "",
        {"op": "join", "name": "coparent1", "phrase": secrets.token_urlsafe(18), "code": inv["invitation"]},
        now,
        [ORIGIN],
    )
    co_state = _set_zone(db, co_key, _read(db, co_key, now), now, radiusMeters=300)
    assert co_state["schoolZones"]["Noah"]["radiusMeters"] == 300

    v_inv, _ = dispatch(
        db,
        key,
        {"op": "invite", "period": co_state["plan"]["id"], "name": "viewer1", "role": "viewer"},
        now,
        [ORIGIN],
    )
    _, v_key = dispatch(
        db,
        "",
        {"op": "join", "name": "viewer1", "phrase": secrets.token_urlsafe(18), "code": v_inv["invitation"]},
        now,
        [ORIGIN],
    )
    with pytest.raises(ValueError):
        _set_zone(db, v_key, _read(db, v_key, now), now, radiusMeters=250)


def test_school_alert_triggers_resolves_and_false_alarm_guards(tmp_path):
    db, key, phrase, device, proof, state = _setup_household(tmp_path, tz_name="UTC")
    state = _set_zone(db, key, state, _ts(2026, 12, 30, 8, 0))

    # 1. Grace window guard: 08:05 (5 min into 08:00 start, grace=10 min) must NOT fire yet.
    t_grace = _ts(2026, 12, 30, 8, 5)
    sync(db, device, proof, {"locationPoints": [{"at": t_grace, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15}]}, t_grace)
    assert _read(db, key, t_grace)["schoolAlerts"] == []

    # 2. Stale backfill guard: point > 30 min old must NOT fire.
    t_now = _ts(2026, 12, 30, 10, 0)
    t_stale = t_now - 1801
    sync(db, device, proof, {"locationPoints": [{"at": t_stale, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15}]}, t_now)
    assert _read(db, key, t_now)["schoolAlerts"] == []

    # 3. Coarse accuracy guard: acc > max(150, radiusMeters=250) must NOT fire.
    sync(db, device, proof, {"locationPoints": [{"at": t_now, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 350}]}, t_now)
    assert _read(db, key, t_now)["schoolAlerts"] == []

    # 4. Accuracy buffer guard: ~290 m away with acc=125 m => 290 - 125 = 165 <= 250 must NOT fire.
    t_edge = _ts(2026, 12, 30, 10, 5)
    sync(db, device, proof, {"locationPoints": [{"at": t_edge, "lat": EDGE_LAT, "lon": EDGE_LON, "acc": 125}]}, t_edge)
    assert _read(db, key, t_edge)["schoolAlerts"] == []

    # 5. Fresh accurate fix outside zone after grace period FIRES alert.
    t_alert = _ts(2026, 12, 30, 10, 15)
    sync(db, device, proof, {"locationPoints": [{"at": t_alert, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 20}]}, t_alert)
    alerts = _read(db, key, t_alert)["schoolAlerts"]
    assert len(alerts) == 1
    alert = alerts[0]
    assert alert["state"] == "active"
    assert alert["child"] == "Noah"
    assert alert["schoolLabel"] == "Lincoln High School"
    assert alert["distanceMeters"] >= 950

    # 6. Duplicate fix in same window updates alert without inserting a second row.
    t_dup = _ts(2026, 12, 30, 10, 25)
    sync(db, device, proof, {"locationPoints": [{"at": t_dup, "lat": AWAY_LAT + 0.002, "lon": AWAY_LON, "acc": 18}]}, t_dup)
    alerts_after_dup = _read(db, key, t_dup)["schoolAlerts"]
    assert len(alerts_after_dup) == 1
    assert alerts_after_dup[0]["id"] == alert["id"]
    assert alerts_after_dup[0]["distanceMeters"] > alert["distanceMeters"]

    # 7. Return inside school zone resolves alert with returnedAt preserved (not deleted).
    t_back = _ts(2026, 12, 30, 10, 40)
    sync(db, device, proof, {"locationPoints": [{"at": t_back, "lat": SCHOOL_LAT, "lon": SCHOOL_LON, "acc": 15}]}, t_back)
    resolved = _read(db, key, t_back)["schoolAlerts"]
    assert len(resolved) == 1
    assert resolved[0]["state"] == "resolved"
    assert resolved[0]["returnedAt"] == t_back

    # 8. Outside school window (Saturday) must NOT fire a new active alert.
    t_sat = _ts(2027, 1, 2, 10, 0)
    sat_key = _relogin(db, phrase, t_sat)
    sync(db, device, proof, {"locationPoints": [{"at": t_sat, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15}]}, t_sat)
    assert all(a["state"] != "active" for a in _read(db, sat_key, t_sat)["schoolAlerts"])


def test_left_campus_prompt_trigger_and_dismiss_dedup(tmp_path):
    db, key, phrase, device, proof, state = _setup_household(tmp_path, tz_name="UTC")
    state = _set_zone(db, key, state, _ts(2026, 12, 30, 8, 0), graceMinutes=20)

    # Confirm child was inside school at 08:02, then leaves at 08:08 (inside 20m grace window).
    # Must trigger promptly without waiting for graceMinutes!
    t_in = _ts(2026, 12, 30, 8, 2)
    t_out = _ts(2026, 12, 30, 8, 8)
    sync(
        db,
        device,
        proof,
        {
            "locationPoints": [
                {"at": t_in, "lat": SCHOOL_LAT, "lon": SCHOOL_LON, "acc": 15},
                {"at": t_out, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15},
            ]
        },
        t_out,
    )
    alerts = _read(db, key, t_out)["schoolAlerts"]
    assert len(alerts) == 1
    aid = alerts[0]["id"]
    assert alerts[0]["state"] == "active"

    # Dismiss WITHOUT passing revision (background Android notification dismiss path).
    t_dismiss = _ts(2026, 12, 30, 8, 12)
    dismissed_state, _ = dispatch(db, key, {"op": "dismissSchoolAlert", "id": aid}, t_dismiss, [ORIGIN])
    assert dismissed_state["action"]["dismissedAlert"]["state"] == "dismissed"
    assert dismissed_state["schoolAlerts"][0]["state"] == "dismissed"
    assert dismissed_state["schoolAlerts"][0]["dismissedBy"] == "parent1"
    assert dismissed_state["schoolAlerts"][0]["dismissedAt"] == t_dismiss
    assert any(ev["event"] == "school_alert_dismissed" for ev in dismissed_state["auditLog"])

    # Still outside in same window: must NOT re-alert.
    t_still_out = _ts(2026, 12, 30, 8, 25)
    sync(db, device, proof, {"locationPoints": [{"at": t_still_out, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 12}]}, t_still_out)
    alerts_after = _read(db, key, t_still_out)["schoolAlerts"]
    assert len(alerts_after) == 1
    assert alerts_after[0]["state"] == "dismissed"

    # Disabled zone never triggers even on Thursday.
    state = _read(db, key, t_still_out)
    state = _set_zone(db, key, state, t_still_out, enabled=False)
    t_thu = _ts(2026, 12, 31, 10, 0)
    thu_key = _relogin(db, phrase, t_thu)
    sync(db, device, proof, {"locationPoints": [{"at": t_thu, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 12}]}, t_thu)
    assert all(a["state"] != "active" for a in _read(db, thu_key, t_thu)["schoolAlerts"])


def test_respects_timezone_and_breaks_and_child_cleanup(tmp_path):
    # America/Los_Angeles is UTC-8 on Dec 30, 2026: 17:00 UTC == 09:00 PST (Wednesday School Hours).
    db, key, _phrase, device, proof, state = _setup_household(tmp_path, tz_name="America/Los_Angeles")
    state = _set_zone(db, key, state, _ts(2026, 12, 30, 17, 0))

    # Add a Wednesday break 09:00-10:00 (ISO weekday 3 = Wednesday in policy.py validate_breaks).
    state, _ = dispatch(
        db,
        key,
        {
            "op": "rules",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "child": "Noah",
            "changes": {"breaks": [{"days": [3], "start": "09:00", "end": "10:00"}]},
        },
        _ts(2026, 12, 30, 17, 0),
        [ORIGIN],
    )
    t_break = _ts(2026, 12, 30, 17, 30)  # 09:30 PST (inside break)
    sync(db, device, proof, {"locationPoints": [{"at": t_break, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15}]}, t_break)
    assert _read(db, key, t_break)["schoolAlerts"] == []

    # After break at 10:15 PST (18:15 UTC): fires alert!
    t_after = _ts(2026, 12, 30, 18, 15)
    sync(db, device, proof, {"locationPoints": [{"at": t_after, "lat": AWAY_LAT, "lon": AWAY_LON, "acc": 15}]}, t_after)
    assert len(_read(db, key, t_after)["schoolAlerts"]) == 1

    # Rename child moves schoolZones & school_alerts cleanly.
    cur = _read(db, key, t_after)
    renamed, _ = dispatch(
        db,
        key,
        {
            "op": "editChild",
            "period": cur["plan"]["id"],
            "revision": cur["revision"],
            "child": "Noah",
            "name": "Sam",
            "profile": "Older Kids",
        },
        t_after,
        [ORIGIN],
    )
    assert "Sam" in renamed["schoolZones"]
    assert "Noah" not in renamed["schoolZones"]
    assert renamed["schoolAlerts"][0]["child"] == "Sam"

    # Delete child clears schoolZones & school_alerts.
    deleted, _ = dispatch(
        db,
        key,
        {
            "op": "deleteChild",
            "period": renamed["plan"]["id"],
            "revision": renamed["revision"],
            "child": "Sam",
        },
        t_after,
        [ORIGIN],
    )
    assert deleted["schoolZones"] == {}
    assert deleted["schoolAlerts"] == []


def test_haversine_sanity():
    assert locations.haversine_meters(SCHOOL_LAT, SCHOOL_LON, SCHOOL_LAT, SCHOOL_LON) == 0.0
    dist = locations.haversine_meters(SCHOOL_LAT, SCHOOL_LON, AWAY_LAT, AWAY_LON)
    assert 980 <= dist <= 1020
