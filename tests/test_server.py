"""Unit tests for the persistent self-hosted aiohttp server and CFES email recovery."""
import asyncio
import hashlib
import hmac
import io
import json
import urllib.parse

from aiohttp.test_utils import TestClient, TestServer
import pytest

from hosted import cfes
from hosted.server import application


class _FakeResp:
    def __init__(self, status: int, body: dict):
        self.status = status
        self._raw = json.dumps(body).encode("utf-8")

    def read(self):
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def test_cfes_hmac_signature_headers_and_validation():
    captured = {}

    def fake_open(req, timeout=10):
        captured["url"] = req.full_url
        captured["headers"] = {k.lower(): v for k, v in req.header_items()}
        captured["body"] = req.data
        return _FakeResp(200, {"ok": True, "accepted": ["parent@example.org"]})

    secret = "s" * 32
    cfes.send_email(
        "parent@example.org",
        "Reset link",
        "Body",
        endpoint="https://cfes.example.org/v1/send",
        client_id="mac-relay-prod",
        from_address="noreply@example.org",
        hmac_secret=secret,
        now=1700000000,
        nonce="fixed_nonce_1234",
        opener=fake_open,
    )
    assert captured["url"] == "https://cfes.example.org/v1/send"
    body = json.loads(captured["body"].decode("utf-8"))
    assert body == {
        "from": "noreply@example.org",
        "to": "parent@example.org",
        "subject": "Reset link",
        "text": "Body",
    }
    expected_sig = hmac.new(
        secret.encode("utf-8"),
        b"1700000000.fixed_nonce_1234." + captured["body"],
        hashlib.sha256,
    ).hexdigest()
    assert captured["headers"]["x-cfes-client"] == "mac-relay-prod"
    assert captured["headers"]["x-cfes-timestamp"] == "1700000000"
    assert captured["headers"]["x-cfes-nonce"] == "fixed_nonce_1234"
    assert captured["headers"]["x-cfes-signature"] == f"sha256={expected_sig}"

    with pytest.raises(cfes.CfesDeliveryError):
        cfes.send_email(
            "parent@example.org",
            "Reset",
            "Body",
            from_address="noreply@example.org",
            hmac_secret=secret,
            opener=lambda req, timeout=10: _FakeResp(200, {"ok": False}),
        )

    with pytest.raises(cfes.CfesDeliveryError):
        cfes.send_email(
            "parent@example.org",
            "Reset",
            "Body",
            from_address="noreply@example.org",
            hmac_secret=secret,
            opener=lambda req, timeout=10: _FakeResp(200, {"ok": True, "accepted": 0}),
        )


def test_server_health_static_origin_auth_and_sync(tmp_path):
    sent = []

    def fake_mailer(to, subject, text):
        sent.append((to, subject, text))

    async def run():
        db = tmp_path / "data" / "kids-phone.sqlite"
        origin = "https://kids.example.org"
        app = application(db, origin, mailer=fake_mailer)
        async with TestClient(TestServer(app)) as client:
            res = await client.get("/health/ready")
            assert res.status == 200
            assert await res.text() == "ready"

            html = await client.get("/")
            assert html.status == 200
            assert "text/html" in html.headers["Content-Type"]
            assert "Family Phone" in await html.text()
            assert html.headers["X-Content-Type-Options"] == "nosniff"
            assert html.headers["Referrer-Policy"] == "no-referrer"

            head = await client.head("/")
            assert head.status == 200
            assert "text/html" in head.headers["Content-Type"]

            js = await client.get("/app.js")
            assert js.status == 200

            missing = await client.get("/nope")
            assert missing.status == 404

            # Missing or wrong Origin rejected.
            bad_origin = await client.post("/api", json={"op": "read"})
            assert bad_origin.status == 403
            wrong_origin = await client.post(
                "/api",
                json={"op": "read"},
                headers={"Origin": "https://evil.example.org"},
            )
            assert wrong_origin.status == 403

            # Register with email (no static recovery code returned).
            reg = await client.post(
                "/api",
                json={
                    "op": "register",
                    "name": "parent.one",
                    "phrase": "correct horse battery",
                    "email": "Parent.One@example.org",
                },
                headers={"Origin": origin},
            )
            assert reg.status == 200
            reg_body = await reg.json()
            assert "recovery" not in reg_body
            assert reg_body["accountEmail"] == "parent.one@example.org"
            assert reg_body["emailRecovery"] is True
            set_cookie = reg.headers.get("Set-Cookie", "")
            assert "kp_parent=" in set_cookie
            assert "HttpOnly" in set_cookie
            assert "Secure" in set_cookie
            assert "SameSite=Strict" in set_cookie
            token = set_cookie.split("kp_parent=", 1)[1].split(";", 1)[0]

            read = await client.post(
                "/api",
                json={"op": "read"},
                headers={"Origin": origin},
                cookies={"kp_parent": token},
            )
            assert read.status == 200
            body = await read.json()
            assert body["user"] == "parent.one"
            assert body["role"] == "owner"

            # Welcome portal link email was sent on registration; clear before testing recovery.
            assert len(sent) == 1
            assert sent[0][0] == "parent.one@example.org"
            assert "web console link" in sent[0][1].lower()
            sent.clear()

            # Unknown email returns generic success and sends no mail.
            unknown = await client.post(
                "/api",
                json={"op": "requestRecovery", "identifier": "nobody@example.org"},
                headers={"Origin": origin},
            )
            assert unknown.status == 200
            assert await unknown.json() == {"recoverySent": True}
            assert sent == []

            # Request recovery by email sends a 15-min reset link.
            req_reset = await client.post(
                "/api",
                json={"op": "requestRecovery", "identifier": "parent.one@example.org"},
                headers={"Origin": origin},
            )
            assert req_reset.status == 200
            assert await req_reset.json() == {"recoverySent": True}
            assert len(sent) == 1
            to, subj, text = sent[0]
            assert to == "parent.one@example.org"
            assert "Reset" in subj
            assert f"{origin}/?reset=" in text
            reset_token = urllib.parse.parse_qs(
                text.split(f"{origin}/?", 1)[1].splitlines()[0]
            )["reset"][0]

            # Complete recovery updates passphrase, invalidates old session, and signs in.
            done = await client.post(
                "/api",
                json={
                    "op": "completeRecovery",
                    "token": reset_token,
                    "phrase": "new stronger passphrase",
                },
                headers={"Origin": origin},
            )
            assert done.status == 200
            done_body = await done.json()
            assert done_body["user"] == "parent.one"
            assert "recovery" not in done_body

            # Replay rejected.
            replay = await client.post(
                "/api",
                json={
                    "op": "completeRecovery",
                    "token": reset_token,
                    "phrase": "another passphrase",
                },
                headers={"Origin": origin},
            )
            assert replay.status == 400

            # Old session is invalidated.
            old_read = await client.post(
                "/api",
                json={"op": "read"},
                headers={"Origin": origin},
                cookies={"kp_parent": token},
            )
            assert (await old_read.json())["signedOut"] is True

            # Update recovery email while authenticated.
            new_cookie = done.headers["Set-Cookie"].split("kp_parent=", 1)[1].split(";", 1)[0]
            upd = await client.post(
                "/api",
                json={"op": "setEmail", "email": "updated@example.org"},
                headers={"Origin": origin},
                cookies={"kp_parent": new_cookie},
            )
            assert upd.status == 200
            assert (await upd.json())["accountEmail"] == "updated@example.org"

            # Login with new passphrase works.
            login = await client.post(
                "/api",
                json={"op": "login", "name": "parent.one", "phrase": "new stronger passphrase"},
                headers={"Origin": origin},
            )
            assert login.status == 200
            assert (await login.json())["accountEmail"] == "updated@example.org"

            # Unauthenticated phone sync fails closed with 403.
            bad_sync = await client.post(
                "/api/kids_phone/sync",
                data=json.dumps({}),
                headers={"Content-Type": "application/json"},
            )
            assert bad_sync.status == 403

        assert db.is_file()
        assert (db.stat().st_mode & 0o777) == 0o600
        assert (db.parent.stat().st_mode & 0o777) == 0o700

    asyncio.run(run())


def test_www_redirects_to_apex(tmp_path):
    async def run():
        db = tmp_path / "data" / "kids-phone.sqlite"
        app = application(db, "https://example.org")
        async with TestClient(TestServer(app)) as client:
            res = await client.get("/", headers={"Host": "www.example.org"}, allow_redirects=False)
            assert res.status == 308
            assert res.headers["Location"] == "https://example.org/"

            res_q = await client.get("/?reset=abc", headers={"Host": "www.example.org:443"}, allow_redirects=False)
            assert res_q.status == 308
            assert res_q.headers["Location"] == "https://example.org/?reset=abc"

    asyncio.run(run())


def test_native_android_session_auth(tmp_path):
    async def run():
        db = tmp_path / "data" / "mobile.sqlite"
        app = application(db, "https://example.org")
        async with TestClient(TestServer(app)) as client:
            # Browser request without Origin is rejected.
            bad = await client.post("/api", json={"op": "register", "name": "parent1", "phrase": "correct horse battery"})
            assert bad.status == 403

            # Browser request with Origin succeeds and never exposes sessionToken.
            web_reg = await client.post(
                "/api",
                headers={"Origin": "https://example.org"},
                json={"op": "register", "name": "webparent", "phrase": "correct horse battery"},
            )
            assert web_reg.status == 200
            web_body = await web_reg.json()
            assert "sessionToken" not in web_body

            # Native Android client without Origin gets sessionToken and can authenticate via header.
            mob_reg = await client.post(
                "/api",
                headers={"X-FamilyPhone-Client": "android"},
                json={"op": "register", "name": "mobparent", "phrase": "correct horse battery"},
            )
            assert mob_reg.status == 200
            mob_body = await mob_reg.json()
            token = mob_body["sessionToken"]
            assert isinstance(token, str) and len(token) >= 20

            client.session.cookie_jar.clear()
            read_res = await client.post(
                "/api",
                headers={"X-FamilyPhone-Client": "android", "X-Parent-Session": token},
                json={"op": "read"},
            )
            assert read_res.status == 200
            read_body = await read_res.json()
            assert read_body["user"] == "mobparent"
            assert "pendingRequests" in read_body

    asyncio.run(run())


def test_legal_and_setup_pages(tmp_path):
    async def run():
        db = tmp_path / "data" / "legal.sqlite"
        app = application(db, "https://example.org")
        async with TestClient(TestServer(app)) as client:
            for route in ("/privacy", "/terms", "/delete-account", "/setup"):
                res = await client.get(route)
                assert res.status == 200
                assert "text/html" in res.headers["Content-Type"]
                assert "Family Phone" in await res.text()

    asyncio.run(run())


def test_first_party_map_tile_proxy_and_disk_cache(tmp_path):
    calls = []
    sample_png = (
        b"\x89PNG\r\n\x1a\n"
        + b"\x00" * 64
    )

    def fake_tile_fetcher(z, x, y, origin):
        calls.append((z, x, y, origin))
        return sample_png

    async def run():
        db = tmp_path / "data" / "tiles.sqlite"
        app = application(db, "https://example.org", tile_fetcher=fake_tile_fetcher)
        async with TestClient(TestServer(app)) as client:
            r1 = await client.get("/api/tiles/15/5196/11505.png")
            assert r1.status == 200
            assert r1.headers["Content-Type"] == "image/png"
            assert "max-age=604800" in r1.headers["Cache-Control"]
            assert await r1.read() == sample_png
            assert len(calls) == 1

            # Second request hits persistent disk cache without calling upstream again.
            r2 = await client.get("/api/tiles/15/5196/11505.png")
            assert r2.status == 200
            assert await r2.read() == sample_png
            assert len(calls) == 1

            # Invalid zoom / out-of-bounds coordinates / traversal rejected as 404.
            for bad in ("/api/tiles/2/0/0.png", "/api/tiles/4/99/0.png", "/api/tiles/15/../1.png"):
                rb = await client.get(bad)
                assert rb.status == 404

    asyncio.run(run())
