from concurrent.futures import ThreadPoolExecutor
from datetime import datetime, timezone
from pathlib import Path

import pytest

from hosted.service import ANNUAL, DAY, MONTHLY, TRIAL_DAYS, anniversary, month_anniversary, refund, request

START = int(datetime(2024, 2, 29, tzinfo=timezone.utc).timestamp())


def test_calendar_periods_and_credits():
    assert anniversary(START) == START + 365 * DAY
    assert anniversary(START - DAY) == START - DAY + 366 * DAY
    for days in (365, 366):
        end = START + days * DAY
        assert refund(START, end, START + DAY - 1) == ANNUAL
        assert refund(START, end, START + DAY) < ANNUAL
        assert refund(START, end, START + 3 * DAY - 1, True) == ANNUAL
        assert refund(START, end, START + 3 * DAY, True) < ANNUAL
        assert refund(START, end, (START + end)//2) == 1000
        assert refund(START, end, (START + end)//2, credited=75) == 925
        assert refund(START, end, end-1) == 1
        assert refund(START, end, end-1, credited=5) == 0
        assert refund(START, end, end) == 0
        assert refund(START, end, end+1) == 0
        with pytest.raises(ValueError):
            refund(START, end, START-1)


@pytest.fixture
def api(tmp_path):
    def call(op, at=START, key="one", **args):
        return request(tmp_path / "stage.sqlite",key,dict(op=op,**args),at)
    return call


def paid(api):
    trial = api("trial")
    purchase = api("subscribe",period=trial["plan"]["id"],acceptAnnual=True)
    return purchase["plan"]["id"]


def test_trial_never_charges_or_accepts_client_pricing(api):
    trial = api("trial")
    key = trial["plan"]["id"]
    with pytest.raises(ValueError):
        api("subscribe",period=key,acceptAnnual=False)
    end = START + TRIAL_DAYS * DAY
    expired = api("tick",end,period=key)
    assert not expired["available"] and len(expired["events"]) == 1
    assert expired["trialDays"] == 14 and expired["monthlyPrice"] == MONTHLY and expired["annualPrice"] == ANNUAL
    with pytest.raises(ValueError):
        api("child", end, period=key, revision=1,name="Demo",profile="Young Kids")
    p = api("subscribe",end,period=key,acceptAnnual=True,price=1,monthly=True)
    assert p["price"] == 1999 and p["plan"]["end"] == anniversary(end) and p["plan"]["interval"] == "annual"
    assert p["events"][-1] == ("charge",1999,end)
    with pytest.raises(ValueError):
        api("subscribe",end,period=key,acceptAnnual=True)


def test_monthly_subscription_and_play_billing(api):
    trial = api("trial", key="monthly-fam")
    key = trial["plan"]["id"]
    sub = api("subscribe", START, key="monthly-fam", period=key, interval="monthly", accept=True, price=1)
    assert sub["plan"]["interval"] == "monthly"
    assert sub["plan"]["amount"] == 299
    assert sub["plan"]["end"] == month_anniversary(START)
    assert sub["events"][-1] == ("charge", 299, START)
    end = sub["plan"]["end"]
    key = sub["plan"]["id"]
    # Monthly reminders fire at 48h, not 14d.
    rem14 = api("tick", end - 14 * DAY, key="monthly-fam", period=key)
    assert all(e[0] != "14d reminder" for e in rem14["events"])
    api("tick", end - 2 * DAY, key="monthly-fam", period=key)
    renewed = api("tick", end, key="monthly-fam", period=key)
    assert [v[0] for v in renewed["events"]] == ["trial", "charge", "48h reminder", "charge"]
    assert renewed["plan"]["amount"] == 299

    play_trial = api("trial", key="play-fam")
    play_key = play_trial["plan"]["id"]
    import secrets
    token = "demo-" + secrets.token_urlsafe(18)
    play = api("verifyPlaySubscription", START, key="play-fam", period=play_key,
               purchaseToken=token, productId="family_phone_household", basePlanId="monthly")
    assert play["plan"]["source"] == "google_play"
    assert play["plan"]["interval"] == "monthly"
    assert play["plan"]["amount"] == 299
    assert token not in str(play)
    assert play["events"][-1] == ("google_play_charge", 299, START)
    with pytest.raises(ValueError):
        api("verifyPlaySubscription", START, key="play-fam", period=play["plan"]["id"],
            purchaseToken="short", productId="family_phone_household", basePlanId="monthly")


def test_reminders_and_renewal(api):
    key = paid(api)
    end = anniversary(START)
    for days in (14,14,2,2):
        api("tick",end-days*DAY,period=key)
    renewed = api("tick",end,period=key)
    assert [v[0] for v in renewed["events"]] == ["trial","charge","14d reminder","48h reminder","charge"]
    with pytest.raises(ValueError):
        api("cancel",end,period=key,quote=1999)
    result = api("cancel",end+2*DAY,period=renewed["plan"]["id"],quote=1999)
    assert result["plan"]["returned"] == 1999


def test_stop_renewal_does_not_cancel(api):
    key = paid(api)
    assert api("stop_renewal",period=key)["available"]
    expired = api("tick",anniversary(START),period=key)
    assert not expired["available"]
    assert [v[0] for v in expired["events"]] == ["trial","charge","renewal off"]


def test_cancel_is_atomic_scoped_and_preserves_policy(api):
    key = paid(api)
    paid(lambda op, **kw: api(op,key="two",**kw))
    with pytest.raises(ValueError):
        api("cancel",key="two",period=key,quote=1999)
    child = api("child",period=key,revision=1,name="Demo",profile="Young Kids")
    home = api("contact",period=key,revision=child["revision"],name="Example",child="Demo",
               family=True,number="+1"+"2025550100")
    assert home["contacts"][0]["child"] is None
    assert not api("read",key="two")["children"]
    last = anniversary(START)-1
    with pytest.raises(ValueError):
        api("cancel",last,period=key,quote=1999)
    assert api("read",last)["available"]
    with ThreadPoolExecutor(6) as pool:
        results = list(pool.map(lambda _: api("cancel",last,period=key,quote=1),range(12)))
    for response in results:
        assert not response["available"]
        assert response["events"][-2:] == [("cancel",0,last),("refund",1,last)]
        assert len(response["events"]) == 4
        for field in ("children","contacts","revision"):
            assert response[field] == home[field]
    with pytest.raises(ValueError):
        api("child",last,period=key,revision=home["revision"],name="Second",profile="Teens")
    assert not api("tick",last+1,period=key)["available"]
    assert api("read",key="two")["available"]


def test_open_graph_metadata_and_no_inline_styles():
    hosted_dir = Path(__file__).resolve().parent.parent / "hosted"
    index_html = (hosted_dir / "index.html").read_text(encoding="utf-8")
    setup_html = (hosted_dir / "setup.html").read_text(encoding="utf-8")
    assert 'style="' not in index_html
    assert 'style="' not in setup_html
    for tag in ('property="og:title"', 'property="og:description"', 'property="og:image"', 'name="twitter:card"'):
        assert tag in index_html, f"Missing {tag} in hosted/index.html"
        assert tag in setup_html, f"Missing {tag} in hosted/setup.html"
    assert "https://familyphone.app/og-family-phone-1200x630.png" in index_html
    assert 'class="freshResetQrImg"' in setup_html


def test_server_accepts_ios_and_android_native_client_headers():
    server_py = (Path(__file__).resolve().parent.parent / "hosted" / "server.py").read_text(encoding="utf-8")
    assert server_py.count('in ("android", "ios")') >= 2


def test_videos_page_is_unlinked_and_csp_safe():
    hosted_dir = Path(__file__).resolve().parent.parent / "hosted"
    videos_html = (hosted_dir / "videos.html").read_text(encoding="utf-8")
    index_html = (hosted_dir / "index.html").read_text(encoding="utf-8")
    setup_html = (hosted_dir / "setup.html").read_text(encoding="utf-8")
    assert 'name="robots" content="noindex, nofollow"' in videos_html
    assert 'style="' not in videos_html
    assert "<script>" not in videos_html
    assert "/videos" not in index_html
    assert "/videos" not in setup_html


def test_ios_child_device_lifecycle(tmp_path):
    import json
    import time
    from hosted.identity import dispatch, initialize
    from hosted.phones import sync

    db = tmp_path / "ios_child.sqlite"
    initialize(db)
    hosts = ["https://familyphone.app"]
    now = int(time.time())

    reg, cookie = dispatch(
        db,
        "",
        {"op": "register", "name": "ios_parent", "phrase": "correct horse battery staple"},
        now,
        hosts,
    )
    period = reg["plan"]["id"]
    added, _ = dispatch(
        db,
        cookie,
        {"op": "child", "period": period, "revision": reg["revision"], "name": "Sam", "profile": "Older Kids"},
        now,
        hosts,
    )
    rev = added["revision"]

    pair_resp, _ = dispatch(
        db,
        cookie,
        {"op": "pair", "period": period, "revision": rev, "child": "Sam"},
        now,
        hosts,
    )
    ticket_val = json.loads(pair_resp["action"]["payload"])["ticket"]

    device_id = "a" * 32
    proof = "b" * 64
    enroll = sync(
        db,
        device_id,
        proof,
        {"ticket": ticket_val, "platform": "ios", "deviceModel": "iPhone 16"},
        now,
    )
    assert enroll["pending"] is True
    code = enroll["confirmation"]

    confirmed, _ = dispatch(
        db,
        cookie,
        {"op": "confirm", "period": period, "revision": rev, "device": device_id, "confirmation": code},
        now,
        hosts,
    )
    rev = confirmed["revision"]

    sync_reply = sync(
        db,
        device_id,
        proof,
        {
            "platform": "ios",
            "deviceModel": "iPhone 16",
            "screenTimeAuth": "approved",
            "screenTimeMode": "child",
            "status": {
                "revision": rev,
                "managed": True,
                "parent": False,
                "locationAccess": "background",
            },
            "locationPoints": [
                {"at": now, "lat": 47.6612, "lon": -122.3421, "acc": 10, "speed": 0.5, "battery": 90}
            ],
            "auditEvents": [
                {"id": "evt-st-auth-1", "at": now, "event": "screen_time_authorized", "detail": "child"}
            ],
        },
        now,
    )
    assert "policy" in sync_reply
    assert sync_reply["ackedLocationAt"] == now
    assert "evt-st-auth-1" in sync_reply["ackedAuditIds"]

    read_state, _ = dispatch(db, cookie, {"op": "read"}, now, hosts)
    phone = read_state["phones"][device_id]
    assert phone["platform"] == "ios"
    assert phone["status"] == "Screen Time protected"
    assert phone["screenTimeAuth"] == "approved"
    assert phone["screenTimeMode"] == "child"
    assert phone["locationAccess"] == "background"
    assert phone["network"] == "matched"

    # Queue remote commands and verify delivery + ack clearance
    for cmd_payload in (
        {"command": "set_recovery_pin", "value": "4829", "isPassword": False, "phrase": "correct horse battery staple"},
        {"command": "unlock_parent_mode", "minutes": 15, "phrase": "correct horse battery staple"},
        {"command": "locate_now"},
        {"command": "lock_kids_mode"},
    ):
        read_state, _ = dispatch(
            db,
            cookie,
            {"op": "deviceCommand", "period": period, "revision": read_state["revision"], "child": "Sam", "device": device_id, **cmd_payload},
            now,
            hosts,
        )

    cmd_reply = sync(
        db,
        device_id,
        proof,
        {"status": {"revision": read_state["revision"], "managed": True, "parent": False}},
        now,
    )
    cmd_ids = [c["id"] for c in cmd_reply.get("deviceCommands", [])]
    assert len(cmd_ids) >= 2
    ack_reply = sync(
        db,
        device_id,
        proof,
        {
            "status": {"revision": read_state["revision"], "managed": True, "parent": False},
            "ackedDeviceCommands": cmd_ids,
        },
        now,
    )
    assert sorted(ack_reply.get("clearedDeviceCommands", [])) == sorted(cmd_ids)
    assert "deviceCommands" not in ack_reply

    # Expired plan returns subscriptionEnded + releaseKiosk
    expired_at = now + (TRIAL_DAYS + 1) * DAY
    expired_reply = sync(
        db,
        device_id,
        proof,
        {"status": {"revision": read_state["revision"], "managed": True, "parent": False}},
        expired_at,
    )
    assert expired_reply["subscriptionEnded"] is True
    assert expired_reply["releaseKiosk"] is True


def test_multi_parent_pins_flow_and_revoke(tmp_path):
    import base64
    import hashlib
    import json
    import time
    from hosted.identity import dispatch, initialize
    from hosted.phones import sync

    db = tmp_path / "multi_pin.sqlite"
    initialize(db)
    hosts = ["https://familyphone.app"]
    now = int(time.time())

    owner_phrase = "correct horse battery staple"
    co_phrase = "another strong test passphrase"
    reg, owner_cookie = dispatch(
        db, "", {"op": "register", "name": "owner_one", "phrase": owner_phrase}, now, hosts
    )
    period = reg["plan"]["id"]
    added, _ = dispatch(
        db, owner_cookie, {"op": "child", "period": period, "revision": reg["revision"], "name": "Sam", "profile": "Older Kids"}, now, hosts
    )
    pair_resp, _ = dispatch(
        db, owner_cookie, {"op": "pair", "period": period, "revision": added["revision"], "child": "Sam"}, now, hosts
    )
    ticket_val = json.loads(pair_resp["action"]["payload"])["ticket"]
    device_id = "c" * 32
    proof = "d" * 64
    enroll = sync(db, device_id, proof, {"ticket": ticket_val, "platform": "ios", "deviceModel": "iPhone SE"}, now)
    confirmed, _ = dispatch(
        db, owner_cookie, {"op": "confirm", "period": period, "revision": added["revision"], "device": device_id, "confirmation": enroll["confirmation"]}, now, hosts
    )

    # Owner sets their own unlock PIN (requires passphrase)
    with pytest.raises((ValueError, KeyError)):
        dispatch(db, owner_cookie, {"op": "setParentPin", "value": "1357", "isPassword": False}, now, hosts)
    st1, _ = dispatch(
        db, owner_cookie, {"op": "setParentPin", "value": "1357", "isPassword": False, "phrase": owner_phrase}, now, hosts
    )
    assert st1["parentPinStatus"]["owner_one"]["hasPin"] is True
    assert "verifier" not in str(st1["parentPinStatus"])
    assert "salt" not in str(st1["parentPinStatus"])

    # Invite and join a co-parent who sets a different PIN
    inv, _ = dispatch(db, owner_cookie, {"op": "invite", "role": "parent", "fullName": "Co Parent", "email": "coparent@example.com"}, now, hosts)
    _, co_cookie = dispatch(
        db, "", {"op": "join", "name": "parent_two", "phrase": co_phrase, "code": inv["invitation"]}, now, hosts
    )
    st2, _ = dispatch(
        db, co_cookie, {"op": "setParentPin", "value": "2468", "isPassword": False, "phrase": co_phrase}, now, hosts
    )
    assert sorted(st2["parentPinStatus"].keys()) == ["owner_one", "parent_two"]

    # Child phone receives BOTH parents' verifiers on sync
    s_reply = sync(db, device_id, proof, {"status": {"revision": st2["revision"], "managed": True, "parent": False}}, now)
    pins_by_parent = {p["parent"]: p for p in s_reply["parentPins"]}
    assert sorted(pins_by_parent.keys()) == ["owner_one", "parent_two"]

    def check_pin(entry, candidate):
        dk = hashlib.pbkdf2_hmac("sha256", candidate.encode("utf-8"), entry["salt"].encode("utf-8"), 600_000, dklen=32)
        return base64.b64encode(dk).decode("ascii") == entry["verifier"]

    assert check_pin(pins_by_parent["owner_one"], "1357")
    assert check_pin(pins_by_parent["parent_two"], "2468")
    assert not check_pin(pins_by_parent["owner_one"], "2468")

    # Removing co-parent revokes their PIN immediately on the child's next sync
    st3, _ = dispatch(db, owner_cookie, {"op": "remove", "name": "parent_two"}, now, hosts)
    s_reply2 = sync(db, device_id, proof, {"status": {"revision": st3["revision"], "managed": True, "parent": False}}, now)
    assert [p["parent"] for p in s_reply2["parentPins"]] == ["owner_one"]
    assert list(st3["parentPinStatus"].keys()) == ["owner_one"]

