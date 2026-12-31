"""Persistent aiohttp server for self-hosted Kids Phone deployments behind HTTPS."""
import asyncio
from collections import Counter
from contextlib import closing
import hashlib
import ipaddress
import json
import logging
import os
from pathlib import Path
import re
import secrets
import sqlite3
import time
from urllib.parse import urlsplit

from aiohttp import web

from . import app_icons, cfes, play_billing, provisioning, tiles
from .identity import dispatch, initialize, resolve_session_tenant
from .phones import sync, sync_icons
from .service import apply_play_rtdn, request as tenant_request

ROOT = Path(__file__).parent
SYNC = "/api/kids_phone/sync"
SYNC_ICONS = "/api/kids_phone/icons"
APP_ICON = "/api/app-icon"
RTDN = "/api/play/rtdn"
HEADERS = {
    "Cache-Control": "private, no-store",
    "Content-Security-Policy": (
        "default-src 'self'; "
        "img-src 'self' data:; "
        "frame-ancestors 'none'; "
        "base-uri 'none'; form-action 'none'; object-src 'none'"
    ),
    "X-Content-Type-Options": "nosniff",
    "Referrer-Policy": "no-referrer",
}
STATIC_FILES = {
    "/": ("index.html", "text/html"),
    "/privacy": ("privacy.html", "text/html"),
    "/terms": ("terms.html", "text/html"),
    "/delete-account": ("delete-account.html", "text/html"),
    "/setup": ("setup.html", "text/html"),
    "/app.js": ("app.js", "text/javascript"),
    "/map.js": ("map.js", "text/javascript"),
    "/studio.js": ("studio.js", "text/javascript"),
    "/phone.js": ("phone.js", "text/javascript"),
    "/webusb-setup.js": ("webusb-setup.js", "text/javascript"),
    "/manifest.webmanifest": ("manifest.webmanifest", "application/manifest+json"),
    "/sw.js": ("sw.js", "text/javascript"),
    "/favicon.svg": ("favicon.svg", "image/svg+xml"),
    "/family-map-replay.svg": ("family-map-replay.svg", "image/svg+xml"),
    "/family-map-scrub.svg": ("family-map-replay.svg", "image/svg+xml"),
    "/landing-map.js": ("landing-map.js", "text/javascript"),
    "/videos": ("videos.html", "text/html"),
    "/videos/": ("videos.html", "text/html"),
    "/videos.css": ("videos.css", "text/css"),
    "/videos.js": ("videos.js", "text/javascript"),
    "/style.css": ("style.css", "text/css"),
    "/.well-known/apple-app-site-association": ("apple-app-site-association", "application/json"),
    "/apple-app-site-association": ("apple-app-site-association", "application/json"),
}


def init_db(db_path: Path) -> None:
    db_path = Path(db_path)
    db_path.parent.mkdir(parents=True, exist_ok=True, mode=0o700)
    os.chmod(db_path.parent, 0o700)
    initialize(db_path)
    with closing(sqlite3.connect(db_path)) as con:
        con.execute("PRAGMA journal_mode=WAL")
        con.execute("PRAGMA synchronous=NORMAL")
        con.commit()
    os.chmod(db_path, 0o600)


def schedule_once(db_path: Path, now: int) -> None:
    """Run one reminder and renewal pass over local households."""
    with closing(sqlite3.connect(db_path)) as con:
        tenants = con.execute("SELECT DISTINCT tenant FROM parents").fetchall()
    for (tenant,) in tenants:
        plan = tenant_request(db_path, tenant, {"op": "read"}, now)["plan"]
        if plan and plan["renew"] and plan["end"] - now <= 14 * 86400:
            try:
                tenant_request(db_path, tenant, {"op": "tick", "period": plan["id"]}, now)
            except ValueError:
                continue


def client_ip(req: web.Request) -> str:
    raw = req.headers.get("CF-Connecting-IP", "").strip()
    if raw:
        try:
            return str(ipaddress.ip_address(raw))
        except ValueError:
            pass
    return req.remote or "unknown"


def application(
    db_path: Path,
    origin: str,
    *,
    clock=None,
    mailer=None,
    play_verifier=None,
    rtdn_secret=None,
    apk_path: Path | None = None,
    tile_fetcher=None,
) -> web.Application:
    origin = origin.rstrip("/")
    if not origin.startswith(("https://", "http://")):
        raise ValueError("KIDS_PHONE_ORIGIN must start with https:// or http://")
    origin_host = (urlsplit(origin).hostname or "").lower()
    secure_cookie = origin.startswith("https://")
    db_path = Path(db_path)
    init_db(db_path)
    now_fn = clock or (lambda: int(time.time()))
    active_mailer = mailer if mailer is not None else (cfes.send_email if cfes.configured() else None)
    active_play_verifier = (
        play_verifier
        if play_verifier is not None
        else (play_billing.verify_subscription if play_billing.configured() else None)
    )
    active_rtdn_secret = rtdn_secret if rtdn_secret is not None else play_billing.rtdn_token()
    active_apk_path = provisioning.resolve_apk_path(apk_path)
    tile_proxy = tiles.TileProxy(
        db_path.parent / "tile_cache",
        origin,
        fetcher=tile_fetcher,
        clock=now_fn,
    )
    lock = asyncio.Lock()
    counts: Counter = Counter()
    tile_counts: Counter = Counter()
    icon_counts: Counter = Counter()
    minute = 0

    def process(path: str, cookie: str, data: dict, device, proof):
        now = now_fn()
        if path == SYNC:
            return sync(db_path, device, proof, data, now), None
        if path == SYNC_ICONS:
            return sync_icons(db_path, device, proof, data, now), None
        return dispatch(
            db_path,
            cookie,
            data,
            now,
            [origin],
            mailer=active_mailer,
            play_verifier=active_play_verifier,
        )

    async def handle(req: web.Request) -> web.Response:
        nonlocal minute
        path = req.path
        if path == "/health/ready":
            return web.Response(text="ready", headers=HEADERS)
        if path == "/favicon.ico":
            return web.Response(
                body=b"" if req.method == "HEAD" else (ROOT / "favicon.svg").read_bytes(),
                content_type="image/svg+xml",
                headers=HEADERS,
            )

        source = hashlib.sha256(client_ip(req).encode()).hexdigest()
        stamp = int(time.monotonic() // 60)
        if stamp != minute:
            minute = stamp
            counts.clear()
            tile_counts.clear()
            icon_counts.clear()
        if path == APP_ICON and req.method in ("GET", "HEAD"):
            icon_counts[source] += 1
            if icon_counts[source] > 1200 or len(icon_counts) > 2048:
                raise web.HTTPTooManyRequests()
            session_tok = req.cookies.get("kp_parent", "")
            if not session_tok and req.headers.get("X-FamilyPhone-Client") in ("android", "ios"):
                session_tok = req.headers.get("X-Parent-Session", "").strip()
                if not session_tok:
                    auth_hdr = req.headers.get("Authorization", "")
                    if auth_hdr.startswith("Bearer "):
                        session_tok = auth_hdr[7:].strip()
            tenant = await asyncio.to_thread(resolve_session_tenant, db_path, session_tok, now_fn())
            if not tenant:
                raise web.HTTPForbidden()
            pkg = req.query.get("pkg", "").strip()
            icon_entry = await asyncio.to_thread(app_icons.get_icon, db_path, pkg)
            if icon_entry is None:
                raise web.HTTPNotFound()
            mime, icon_bytes, etag_val = icon_entry
            etag_hdr = f'"{etag_val}"'
            if req.headers.get("If-None-Match") == etag_hdr:
                return web.HTTPNotModified(headers={"ETag": etag_hdr})
            has_ver = bool(req.query.get("v", "").strip())
            cache_ctrl = "private, max-age=604800, immutable" if has_ver else "private, max-age=3600"
            return web.Response(
                body=b"" if req.method == "HEAD" else icon_bytes,
                content_type=mime,
                headers={
                    "Cache-Control": cache_ctrl,
                    "ETag": etag_hdr,
                    "X-Content-Type-Options": "nosniff",
                    "Referrer-Policy": "no-referrer",
                },
            )
        tile_coords = tiles.parse_tile_path(path) if req.method in ("GET", "HEAD") else None
        if tile_coords is not None:
            tile_counts[source] += 1
            if tile_counts[source] > 1200 or len(tile_counts) > 2048:
                raise web.HTTPTooManyRequests()
            z, tx, ty = tile_coords
            png = await tile_proxy.get_tile(z, tx, ty)
            if png is None:
                raise web.HTTPBadGateway()
            return web.Response(
                body=b"" if req.method == "HEAD" else png,
                content_type="image/png",
                headers={
                    "Cache-Control": "public, max-age=604800, immutable",
                    "X-Content-Type-Options": "nosniff",
                    "Referrer-Policy": "no-referrer",
                },
            )
        counts[source] += 1
        if counts[source] > 180 or len(counts) > 2048:
            raise web.HTTPTooManyRequests()

        if req.method in ("GET", "HEAD"):
            req_host = req.headers.get("Host", "").split(":", 1)[0].lower()
            if origin_host and req_host == f"www.{origin_host}":
                raise web.HTTPPermanentRedirect(location=f"{origin}{req.rel_url}", headers=HEADERS)
            if path == "/api/provisioning-status":
                avail = provisioning.apk_available(active_apk_path)
                payload_bytes = json.dumps(
                    {
                        "available": avail,
                        "component": provisioning.ADMIN_COMPONENT,
                        "downloadUrl": f"{origin}{provisioning.DOWNLOAD_PATH}",
                    }
                ).encode("utf-8")
                return web.Response(
                    body=b"" if req.method == "HEAD" else payload_bytes,
                    content_type="application/json",
                    charset="utf-8",
                    headers=HEADERS,
                )
            if path == "/api/provisioning-qr.svg":
                svg_bytes = provisioning.render_provisioning_qr_svg(origin, active_apk_path)
                if svg_bytes is None:
                    raise web.HTTPNotFound()
                return web.Response(
                    body=b"" if req.method == "HEAD" else svg_bytes,
                    content_type="image/svg+xml",
                    charset="utf-8",
                    headers=HEADERS,
                )
            if path == "/demo.mp4":
                demo_mp4 = active_apk_path.parent / "demo.mp4"
                if not demo_mp4.is_file():
                    raise web.HTTPNotFound()
                return web.FileResponse(
                    demo_mp4,
                    headers={
                        "Content-Type": "video/mp4",
                        "Cache-Control": "public, max-age=300",
                        "X-Content-Type-Options": "nosniff",
                    },
                )
            if path == "/og-family-phone-1200x630.png":
                og_png = active_apk_path.parent / "og-family-phone-1200x630.png"
                if not og_png.is_file():
                    raise web.HTTPNotFound()
                return web.FileResponse(
                    og_png,
                    headers={
                        "Content-Type": "image/png",
                        "Cache-Control": "public, max-age=3600",
                        "X-Content-Type-Options": "nosniff",
                    },
                )
            if path.startswith("/media/") and path != "/media/":
                fname = path[len("/media/"):]
                if not re.fullmatch(r"[A-Za-z0-9._-]+\.(png|webp)", fname):
                    raise web.HTTPNotFound()
                media_file = active_apk_path.parent / "media" / fname
                if not media_file.is_file():
                    raise web.HTTPNotFound()
                ctype = "image/webp" if media_file.suffix.lower() == ".webp" else "image/png"
                return web.FileResponse(
                    media_file,
                    headers={
                        "Content-Type": ctype,
                        "Cache-Control": "public, max-age=3600",
                        "X-Content-Type-Options": "nosniff",
                    },
                )
            if path.startswith("/videos/") and path != "/videos/":
                fname = path[len("/videos/"):]
                if not re.fullmatch(r"[A-Za-z0-9._-]+\.(mp4|srt|json)", fname):
                    raise web.HTTPNotFound()
                video_file = active_apk_path.parent / "videos" / fname
                if not video_file.is_file():
                    raise web.HTTPNotFound()
                ext = video_file.suffix.lower()
                mime_map = {
                    ".mp4": "video/mp4",
                    ".srt": "text/plain; charset=utf-8",
                    ".json": "application/json",
                }
                return web.FileResponse(
                    video_file,
                    headers={
                        "Content-Type": mime_map[ext],
                        "Cache-Control": "public, max-age=300",
                        "X-Content-Type-Options": "nosniff",
                    },
                )
            if path == provisioning.DOWNLOAD_PATH:
                if not provisioning.apk_available(active_apk_path):
                    raise web.HTTPNotFound()
                return web.FileResponse(
                    active_apk_path,
                    headers={
                        "Content-Type": "application/vnd.android.package-archive",
                        "Cache-Control": "no-store",
                        "X-Content-Type-Options": "nosniff",
                    },
                )
            item = STATIC_FILES.get(path)
            if not item:
                raise web.HTTPNotFound()
            name, mime = item
            resp_headers = dict(HEADERS)
            if path == "/sw.js":
                resp_headers["Service-Worker-Allowed"] = "/"
            return web.Response(
                body=b"" if req.method == "HEAD" else (ROOT / name).read_bytes(),
                content_type=mime,
                charset="utf-8",
                headers=resp_headers,
            )

        if req.method != "POST" or path not in ("/api", SYNC, SYNC_ICONS, RTDN):
            raise web.HTTPNotFound()

        if path == RTDN:
            if not active_rtdn_secret:
                raise web.HTTPServiceUnavailable()
            supplied = req.query.get("token", "").strip()
            if not supplied:
                auth_header = req.headers.get("Authorization", "")
                if auth_header.startswith("Bearer "):
                    supplied = auth_header[7:].strip()
            if not supplied or not secrets.compare_digest(supplied, active_rtdn_secret):
                raise web.HTTPForbidden()
            if req.content_length and req.content_length > 65536:
                raise web.HTTPRequestEntityTooLarge(max_size=65536, actual_size=req.content_length)
            raw_body = await req.read()
            if len(raw_body) > 65536:
                raise web.HTTPRequestEntityTooLarge(max_size=65536, actual_size=len(raw_body))
            try:
                payload = json.loads(raw_body)
                notif = play_billing.parse_rtdn_push(payload)
            except (TypeError, ValueError):
                raise web.HTTPBadRequest()
            if notif["kind"] == "test":
                return web.json_response({"ok": True, "test": True}, headers=HEADERS)
            try:
                async with lock:
                    outcome = await asyncio.to_thread(
                        apply_play_rtdn,
                        db_path,
                        notif,
                        now_fn(),
                        play_verifier=active_play_verifier,
                    )
            except Exception as exc:
                logging.error("Play RTDN handling failed (%s)", type(exc).__name__)
                raise web.HTTPServiceUnavailable()
            return web.json_response({"ok": True, **outcome}, headers=HEADERS)

        native_client = req.headers.get("X-FamilyPhone-Client") in ("android", "ios")
        if path not in (SYNC, SYNC_ICONS):
            origin_ok = req.headers.get("Origin") == origin or (
                native_client and "Origin" not in req.headers
            )
            if not origin_ok or req.content_type != "application/json":
                raise web.HTTPForbidden()

        if path == SYNC and (not req.content_length or req.content_length > 16384):
            raise web.HTTPRequestEntityTooLarge(max_size=16384, actual_size=req.content_length or 0)
        if path == SYNC_ICONS and (not req.content_length or req.content_length > 262144):
            raise web.HTTPRequestEntityTooLarge(max_size=262144, actual_size=req.content_length or 0)

        try:
            data = json.loads(await req.read())
            if type(data) is not dict or (path not in (SYNC, SYNC_ICONS) and data.get("op") == "tick"):
                raise ValueError
            if path not in (SYNC, SYNC_ICONS) and data.get("op") in (
                "register",
                "recover",
                "requestRecovery",
                "completeRecovery",
                "login",
                "join",
                "parentAccess",
            ):
                counts[(source, "account")] += 1
                if counts[(source, "account")] > 15:
                    raise web.HTTPTooManyRequests()
            if path not in (SYNC, SYNC_ICONS) and data.get("op") == "listing":
                counts[(source, "listing")] += 1
                if counts[(source, "listing")] > 6:
                    raise web.HTTPTooManyRequests()

            session_token = req.cookies.get("kp_parent", "")
            if native_client and not session_token:
                header_token = req.headers.get("X-Parent-Session", "").strip()
                if not header_token:
                    auth_header = req.headers.get("Authorization", "")
                    if auth_header.startswith("Bearer "):
                        header_token = auth_header[7:].strip()
                session_token = header_token

            async def execute():
                async with lock:
                    return await asyncio.to_thread(
                        process,
                        path,
                        session_token,
                        data,
                        req.headers.get("X-Device"),
                        req.headers.get("X-Device-Proof"),
                    )

            result, key = await execute()
            if path == SYNC and result == {"changed": False}:
                await asyncio.sleep(4)
                result, key = await execute()
        except (
            TypeError,
            AttributeError,
            KeyError,
            ValueError,
            RecursionError,
            PermissionError,
            AssertionError,
            sqlite3.IntegrityError,
        ):
            raise web.HTTPForbidden() if path in (SYNC, SYNC_ICONS) else web.HTTPBadRequest()
        except web.HTTPException:
            raise
        except Exception as exc:
            logging.error("Hosted transaction unavailable (%s)", type(exc).__name__)
            raise web.HTTPServiceUnavailable()

        if native_client and key:
            result = {**result, "sessionToken": key}
        reply = web.json_response(result, headers=HEADERS)
        if key is not None:
            reply.set_cookie(
                "kp_parent",
                key,
                path="/",
                secure=secure_cookie,
                httponly=True,
                samesite="Strict",
            )
        return reply

    async def scheduler(app: web.Application):
        stop = asyncio.Event()

        async def loop():
            while not stop.is_set():
                try:
                    await asyncio.wait_for(stop.wait(), timeout=60)
                    break
                except asyncio.TimeoutError:
                    try:
                        async with lock:
                            await asyncio.to_thread(schedule_once, db_path, now_fn())
                    except Exception as exc:
                        logging.error("Scheduler pass failed (%s)", type(exc).__name__)

        task = asyncio.create_task(loop())
        yield
        stop.set()
        await task

    app = web.Application(client_max_size=1500000)
    app.cleanup_ctx.append(scheduler)
    app.router.add_route("*", "/{path:.*}", handle)
    return app


def main() -> None:
    env = os.environ
    origin = env.get("KIDS_PHONE_ORIGIN", "").strip()
    if not origin:
        raise SystemExit("KIDS_PHONE_ORIGIN is required")
    db_path = Path(env.get("KIDS_PHONE_DB", "/var/lib/kids-phone/kids-phone.sqlite"))
    host = env.get("KIDS_PHONE_HOST", "0.0.0.0")
    port = int(env.get("KIDS_PHONE_PORT", "8080"))
    web.run_app(application(db_path, origin), host=host, port=port, access_log=None)


if __name__ == "__main__":
    main()
