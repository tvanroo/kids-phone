"""Unit tests for the persistent self-hosted aiohttp server."""
import asyncio
import json

from aiohttp.test_utils import TestClient, TestServer

from hosted.server import application


def test_server_health_static_origin_auth_and_sync(tmp_path):
    async def run():
        db = tmp_path / "data" / "kids-phone.sqlite"
        origin = "https://kids.example.org"
        app = application(db, origin)
        async with TestClient(TestServer(app)) as client:
            res = await client.get("/health/ready")
            assert res.status == 200
            assert await res.text() == "ready"

            html = await client.get("/")
            assert html.status == 200
            assert "text/html" in html.headers["Content-Type"]
            assert "Kids Phone" in await html.text()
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

            # Register, login, and read with persistent SQLite backing.
            reg = await client.post(
                "/api",
                json={"op": "register", "name": "parent.one", "phrase": "correct horse battery"},
                headers={"Origin": origin},
            )
            assert reg.status == 200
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
