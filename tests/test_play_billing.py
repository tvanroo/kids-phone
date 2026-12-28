import base64
from datetime import datetime, timezone
import json
import secrets
from unittest.mock import patch

from aiohttp.test_utils import TestClient, TestServer
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
import pytest

from hosted import play_billing
from hosted.identity import dispatch, initialize
from hosted.phones import sync
from hosted.server import application
from hosted.service import DAY, request

NOW = int(datetime(2026, 12, 28, 12, 0, tzinfo=timezone.utc).timestamp())
ORIGIN = "https://familyphone.app"


def _make_sa():
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("ascii")
    return {
        "client_email": "play-test@example.com",
        "private_key": pem,
        "token_uri": "https://oauth2.googleapis.com/token",
    }


class _FakeResp:
    def __init__(self, body: dict):
        self._raw = json.dumps(body).encode("utf-8")

    def read(self):
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def _rtdn_body(inner: dict) -> dict:
    encoded = base64.b64encode(json.dumps(inner).encode("utf-8")).decode("ascii")
    return {"message": {"data": encoded, "messageId": "1"}}


def test_get_access_token_and_verify_subscription():
    play_billing._token_cache.clear()
    sa = _make_sa()
    calls = []
    oauth_holder = {"val": ""}

    def fake_opener(req, timeout=10):
        calls.append(req)
        if req.full_url == sa["token_uri"]:
            body = req.data.decode("utf-8")
            assert "grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Ajwt-bearer" in body
            assertion = body.split("assertion=", 1)[1].split("&", 1)[0]
            parts = assertion.split(".")
            assert len(parts) == 3
            pad = lambda s: s + "=" * (-len(s) % 4)
            header = json.loads(base64.urlsafe_b64decode(pad(parts[0])))
            claims = json.loads(base64.urlsafe_b64decode(pad(parts[1])))
            assert header == {"alg": "RS256", "typ": "JWT"}
            assert claims["iss"] == sa["client_email"]
            assert claims["scope"] == play_billing.SCOPE
            assert claims["aud"] == sa["token_uri"]
            fake_oauth = "oauth-" + secrets.token_urlsafe(8)
            oauth_holder["val"] = fake_oauth
            return _FakeResp({"access_token": fake_oauth, "expires_in": 3600})
        assert req.get_header("Authorization") == "Bearer " + oauth_holder["val"]
        return _FakeResp(
            {
                "subscriptionState": state_holder["state"],
                "lineItems": [
                    {
                        "productId": "family_phone_household",
                        "expiryTime": state_holder["expiry"],
                        "offerDetails": {"basePlanId": "annual"},
                        "autoRenewingPlan": {"autoRenewEnabled": state_holder["renew"]},
                    }
                ],
            }
        )

    future = datetime.fromtimestamp(NOW + 30 * DAY, timezone.utc).isoformat().replace("+00:00", "Z")
    past = datetime.fromtimestamp(NOW - DAY, timezone.utc).isoformat().replace("+00:00", "Z")
    state_holder = {"state": "SUBSCRIPTION_STATE_ACTIVE", "expiry": future, "renew": True}
    token = "play-" + secrets.token_urlsafe(24)

    res_active = play_billing.verify_subscription(token, sa=sa, now=NOW, opener=fake_opener)
    assert res_active["active"] is True
    assert res_active["cancelled"] is False
    assert res_active["expired"] is False
    assert res_active["basePlanId"] == "annual"
    assert res_active["autoRenew"] is True
    assert res_active["expiryTime"] == NOW + 30 * DAY

    state_holder.update(state="SUBSCRIPTION_STATE_CANCELED", expiry=future, renew=False)
    res_canceled = play_billing.verify_subscription(token, sa=sa, now=NOW, opener=fake_opener)
    assert res_canceled["active"] is True
    assert res_canceled["cancelled"] is True
    assert res_canceled["expired"] is False
    assert res_canceled["autoRenew"] is False

    state_holder.update(state="SUBSCRIPTION_STATE_EXPIRED", expiry=past, renew=False)
    res_expired = play_billing.verify_subscription(token, sa=sa, now=NOW, opener=fake_opener)
    assert res_expired["active"] is False
    assert res_expired["cancelled"] is True
    assert res_expired["expired"] is True

    # Cached OAuth token should be reused across all 3 verify calls (1 token POST + 3 GETs).
    assert sum(1 for c in calls if c.full_url == sa["token_uri"]) == 1


def test_parse_rtdn_push():
    test_notif = play_billing.parse_rtdn_push(
        _rtdn_body({"packageName": "app.familyphone", "testNotification": {"version": "1.0"}})
    )
    assert test_notif == {"kind": "test", "packageName": "app.familyphone"}

    sample_tok = secrets.token_urlsafe(16)
    sub_notif = play_billing.parse_rtdn_push(
        _rtdn_body(
            {
                "packageName": "app.familyphone",
                "subscriptionNotification": {
                    "version": "1.0",
                    "notificationType": 12,
                    "purchaseToken": sample_tok,
                    "subscriptionId": "family_phone_household",
                },
            }
        )
    )
    assert sub_notif == {
        "kind": "subscription",
        "packageName": "app.familyphone",
        "notificationType": 12,
        "purchaseToken": sample_tok,
        "subscriptionId": "family_phone_household",
    }

    for bad in ({}, {"message": {}}, {"message": {"data": "not-base64!!!"}}, _rtdn_body({"packageName": "x"})):
        with pytest.raises(ValueError):
            play_billing.parse_rtdn_push(bad)


def test_verify_play_subscription_with_verifier_and_idempotency(tmp_path):
    db = tmp_path / "play.sqlite"
    trial = request(db, "fam1", {"op": "trial"}, NOW)
    period_id = trial["plan"]["id"]
    token = secrets.token_urlsafe(24)

    def reject_verifier(_tok):
        return {
            "active": False,
            "expired": True,
            "cancelled": True,
            "productId": "family_phone_household",
            "basePlanId": "monthly",
            "expiryTime": NOW - 10,
            "autoRenew": False,
            "subscriptionState": "SUBSCRIPTION_STATE_EXPIRED",
        }

    with pytest.raises(ValueError):
        request(
            db,
            "fam1",
            {
                "op": "verifyPlaySubscription",
                "period": period_id,
                "purchaseToken": token,
                "productId": "family_phone_household",
                "basePlanId": "monthly",
            },
            NOW,
            play_verifier=reject_verifier,
        )

    def accept_verifier(_tok):
        return {
            "active": True,
            "expired": False,
            "cancelled": False,
            "productId": "family_phone_household",
            "basePlanId": "annual",
            "expiryTime": NOW + 365 * DAY,
            "autoRenew": True,
            "subscriptionState": "SUBSCRIPTION_STATE_ACTIVE",
        }

    first = request(
        db,
        "fam1",
        {
            "op": "verifyPlaySubscription",
            "period": period_id,
            "purchaseToken": token,
            "productId": "family_phone_household",
            "basePlanId": "monthly",
        },
        NOW,
        play_verifier=accept_verifier,
    )
    assert first["plan"]["source"] == "google_play"
    assert first["plan"]["interval"] == "annual"
    assert first["plan"]["end"] == NOW + 365 * DAY
    assert first["plan"]["playState"] == "SUBSCRIPTION_STATE_ACTIVE"
    assert len([e for e in first["events"] if e[0] == "google_play_charge"]) == 1

    # Calling again with the exact same active token must be idempotent (no period rotation or double charge).
    second = request(
        db,
        "fam1",
        {
            "op": "verifyPlaySubscription",
            "period": first["plan"]["id"],
            "purchaseToken": token,
            "productId": "family_phone_household",
            "basePlanId": "annual",
        },
        NOW + 60,
        play_verifier=accept_verifier,
    )
    assert second["plan"]["id"] == first["plan"]["id"]
    assert len([e for e in second["events"] if e[0] == "google_play_charge"]) == 1


@pytest.mark.asyncio
async def test_rtdn_webhook_auth_and_auto_release_kiosk(tmp_path):
    db = tmp_path / "server.sqlite"
    initialize(db)

    # 503 when RTDN secret is not configured.
    unconf_app = application(db, ORIGIN, clock=lambda: NOW, rtdn_secret="")
    async with TestClient(TestServer(unconf_app)) as client:
        resp = await client.post(
            "/api/play/rtdn",
            json=_rtdn_body({"packageName": "app.familyphone", "testNotification": {"version": "1.0"}}),
        )
        assert resp.status == 503

    rtdn_secret = secrets.token_urlsafe(20)
    app = application(db, ORIGIN, clock=lambda: NOW, rtdn_secret=rtdn_secret)

    # Register household, pair a child phone, and activate Play subscription.
    state, key = dispatch(db, "", {"op": "register", "name": "parent1", "phrase": secrets.token_urlsafe(18)}, NOW)
    state, _ = dispatch(
        db,
        key,
        {"op": "child", "period": state["plan"]["id"], "revision": state["revision"], "name": "Kid", "profile": "Older Kids"},
        NOW,
    )
    with patch("segno.make") as encode:
        state, _ = dispatch(
            db,
            key,
            {"op": "pair", "period": state["plan"]["id"], "revision": state["revision"], "child": "Kid"},
            NOW,
            [ORIGIN],
        )
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    device, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, device, proof, {"ticket": ticket}, NOW)
    state, _ = dispatch(
        db,
        key,
        {
            "op": "confirm",
            "period": state["plan"]["id"],
            "revision": state["revision"],
            "device": device,
            "confirmation": pending["confirmation"],
        },
        NOW,
    )
    play_token = secrets.token_urlsafe(24)
    state, _ = dispatch(
        db,
        key,
        {
            "op": "verifyPlaySubscription",
            "period": state["plan"]["id"],
            "purchaseToken": play_token,
            "productId": "family_phone_household",
            "basePlanId": "monthly",
        },
        NOW,
    )
    assert state["available"] is True

    async with TestClient(TestServer(app)) as client:
        # 403 on missing or wrong token.
        bad1 = await client.post(
            "/api/play/rtdn",
            json=_rtdn_body({"packageName": "app.familyphone", "testNotification": {"version": "1.0"}}),
        )
        assert bad1.status == 403
        bad2 = await client.post(
            "/api/play/rtdn?token=wrong",
            json=_rtdn_body({"packageName": "app.familyphone", "testNotification": {"version": "1.0"}}),
        )
        assert bad2.status == 403

        # 200 on valid test notification (query param).
        ok_test = await client.post(
            f"/api/play/rtdn?token={rtdn_secret}",
            json=_rtdn_body({"packageName": "app.familyphone", "testNotification": {"version": "1.0"}}),
        )
        assert ok_test.status == 200
        assert (await ok_test.json()) == {"ok": True, "test": True}

        # 200 on REVOKED (12) notification via Bearer header -> subscription deactivated.
        revoked = await client.post(
            "/api/play/rtdn",
            headers={"Authorization": f"Bearer {rtdn_secret}"},
            json=_rtdn_body(
                {
                    "packageName": "app.familyphone",
                    "subscriptionNotification": {
                        "version": "1.0",
                        "notificationType": 12,
                        "purchaseToken": play_token,
                        "subscriptionId": "family_phone_household",
                    },
                }
            ),
        )
        assert revoked.status == 200
        data = await revoked.json()
        assert data["ok"] is True and data["handled"] is True and data["active"] is False

        # Child phone's next sync must receive subscriptionEnded + releaseKiosk.
        child_reply = await client.post(
            "/api/kids_phone/sync",
            headers={"X-Device": device, "X-Device-Proof": proof},
            json={},
        )
        assert child_reply.status == 200
        assert (await child_reply.json()) == {
            "subscriptionEnded": True,
            "releaseKiosk": True,
            "reason": "cancelled",
        }
