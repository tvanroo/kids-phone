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


def test_og_image_endpoint_serves_png_and_handles_missing(tmp_path):
    import asyncio
    from aiohttp.test_utils import TestClient, TestServer
    from hosted.server import application

    async def exercise():
        db = tmp_path / "og.sqlite"
        apk = tmp_path / "familyphone.apk"
        apk.write_bytes(b"apk")
        app = application(db, "https://familyphone.app", apk_path=apk)
        async with TestClient(TestServer(app)) as client:
            r_miss = await client.get("/og-family-phone-1200x630.png")
            assert r_miss.status == 404
            og_file = tmp_path / "og-family-phone-1200x630.png"
            og_file.write_bytes(b"\x89PNG\r\n\x1a\n" + b"0" * 16)
            r_ok = await client.get("/og-family-phone-1200x630.png")
            assert r_ok.status == 200
            assert r_ok.headers["Content-Type"] == "image/png"
            assert "public, max-age=3600" in r_ok.headers["Cache-Control"]
            assert await r_ok.read() == og_file.read_bytes()

    asyncio.run(exercise())
