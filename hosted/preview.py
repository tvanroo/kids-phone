"""Run python -m hosted.preview. Local synthetic demo only."""
import sqlite3
from contextlib import closing
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
from . import app_icons
from .identity import dispatch, initialize, resolve_session_tenant
import tempfile
import time
from threading import Event, Thread

from .service import request
from .phones import sync, sync_icons

ROOT = Path(__file__).parent


class Preview(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, content, mime, cookie=None):
        self.send_response(200)
        self.send_header("Content-Type", mime + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Security-Policy", "default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; "
                         "base-uri 'none'; form-action 'none'; object-src 'none'")
        if cookie is not None:
            self.send_header("Set-Cookie", f"kp_parent={cookie}; Path=/; HttpOnly; SameSite=Strict")
        self.end_headers()
        self.wfile.write(content)

    def valid(self):
        return self.headers.get("Host") in self.server.authorities

    def session(self):
        cookies = SimpleCookie(self.headers.get("Cookie", ""))
        item = cookies.get("kp_parent")
        return item.value if item else ""

    def do_GET(self):
        from urllib.parse import urlsplit
        if self.server.phone_only or not self.valid():
            return self.send_error(403)
        clean_path = urlsplit(self.path).path
        if clean_path == "/":
            return self.send((ROOT / "index.html").read_bytes(), "text/html")
        if clean_path in ("/setup", "/privacy", "/terms", "/delete-account"):
            return self.send((ROOT / f"{clean_path[1:]}.html").read_bytes(), "text/html")
        if clean_path == "/api/app-icon":
            from urllib.parse import parse_qs
            tenant = resolve_session_tenant(self.server.db, self.session(), self.server.clock())
            if not tenant:
                return self.send_error(403)
            pkg = (parse_qs(urlsplit(self.path).query).get("pkg") or [""])[0].strip()
            found = app_icons.get_icon(self.server.db, pkg)
            if not found:
                return self.send_error(404)
            mime, raw, etag_val = found
            self.send_response(200)
            self.send_header("Content-Type", mime)
            self.send_header("ETag", f'"{etag_val}"')
            self.send_header("Cache-Control", "private, max-age=86400")
            self.end_headers()
            return self.wfile.write(raw)
        if clean_path == "/api/provisioning-status":
            from . import provisioning
            apk = provisioning.resolve_apk_path()
            return self.send(
                json.dumps({"available": provisioning.apk_available(apk), "component": provisioning.ADMIN_COMPONENT}).encode(),
                "application/json",
            )
        if clean_path == "/api/provisioning-qr.svg":
            from . import provisioning
            svg = provisioning.render_provisioning_qr_svg(self.server.origin, provisioning.resolve_apk_path())
            if svg is None:
                return self.send_error(404)
            return self.send(svg, "image/svg+xml")
        if clean_path in ("/favicon.svg", "/family-map-replay.svg"):
            return self.send((ROOT / clean_path[1:]).read_bytes(), "image/svg+xml")
        if clean_path == "/family-map-scrub.svg":
            return self.send((ROOT / "family-map-replay.svg").read_bytes(), "image/svg+xml")
        if clean_path in ("/app.js", "/map.js", "/studio.js", "/phone.js", "/webusb-setup.js", "/style.css"):
            return self.send((ROOT / clean_path[1:]).read_bytes(),
                             "text/javascript" if clean_path.endswith(".js") else "text/css")
        self.send_error(404)

    def do_POST(self):
        if self.server.phone_only:
            if self.valid() and self.path == "/bridge":
                from .link import exchange
                auth = self.headers.get("Authorization","")
                try:
                    if not auth.startswith("Bearer "):
                        raise ValueError
                    summary = exchange(self.server.db,auth[7:],self.server.clock())
                    return self.send(json.dumps(summary).encode(),"application/json")
                except ValueError:
                    return self.send_error(403)
            try:
                size = int(self.headers["Content-Length"])
                if not self.valid():
                    raise ValueError
                if self.path == "/api/kids_phone/icons":
                    if not 0 < size <= 262144:
                        raise ValueError
                    reply = sync_icons(self.server.db, self.headers["X-Device"], self.headers["X-Device-Proof"],
                                       json.loads(self.rfile.read(size)), self.server.clock())
                else:
                    if self.path != "/api/kids_phone/sync" or not 0 < size <= 16384:
                        raise ValueError
                    reply = sync(self.server.db,self.headers["X-Device"],self.headers["X-Device-Proof"],
                                 json.loads(self.rfile.read(size)),self.server.clock())
            except (ValueError,TypeError,KeyError,AttributeError,PermissionError,sqlite3.IntegrityError):
                return self.send_error(403)
            return self.send(json.dumps(reply).encode(),"application/json")
        key = self.session()
        if not (self.valid() and self.path == "/api" and
                self.headers.get("Origin") == self.server.origin and
                self.headers.get_content_type() == "application/json"):
            return self.send_error(403)
        try:
            size = int(self.headers["Content-Length"])
            if not 0 < size <= 1500000:
                raise ValueError
            data = json.loads(self.rfile.read(size))
            if data["op"] == "tick":
                raise ValueError
            result, cookie = dispatch(self.server.db, key, data, self.server.clock(), self.server.hosts)
        except (KeyError, ValueError, TypeError, AttributeError, PermissionError, AssertionError, RecursionError):
            return self.send_error(400)
        self.send(json.dumps(result).encode(), "application/json", cookie)


def schedule(server):
    """Run one reminder and renewal pass over local simulated households."""
    with closing(sqlite3.connect(server.db)) as con:
        tenants = con.execute("SELECT DISTINCT tenant FROM parents").fetchall()
    for (tenant,) in tenants:
        now = server.clock()
        plan = request(server.db, tenant, {"op":"read"}, now)["plan"]
        if plan and plan["renew"] and plan["end"] - now <= 14 * 86400:
            try:
                request(server.db, tenant, {"op":"tick","period":plan["id"]}, now)
            except ValueError:
                # A concurrent change invalidated the period. Re-read on the next pass.
                continue


def serve(db, port=0, *, tls=None, hosts=()):
    server = ThreadingHTTPServer(("127.0.0.1", port), Preview)
    server.db = db
    server.phone_only = tls is not None
    server.hosts = hosts
    server.clock = lambda: int(time.time())
    initialize(db)
    server.origin = f"http://127.0.0.1:{server.server_port}"
    if tls:
        server.socket = tls.wrap_socket(server.socket, server_side=True)
        server.origin = server.origin.replace("http:", "https:")
    server.authorities = {server.origin.split("://")[1]}
    return server


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as folder, serve(Path(folder) / "demo.sqlite") as demo:
        print(demo.origin, flush=True)
        stopped = Event()

        def reminders():
            while not stopped.wait(60):
                schedule(demo)

        worker = Thread(target=reminders, daemon=True)
        worker.start()
        try:
            demo.serve_forever()
        finally:
            stopped.set()
            worker.join()
