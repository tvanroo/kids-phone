"""Run python -m hosted.preview. Local synthetic demo only."""
import hashlib
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import secrets
import tempfile
import time
from threading import Event, Thread

from .service import request

ROOT = Path(__file__).parent


class Preview(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def send(self, content, mime, cookie=None):
        self.send_response(200)
        self.send_header("Content-Type", mime + "; charset=utf-8")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; "
                         "base-uri 'none'; form-action 'none'; object-src 'none'")
        if cookie:
            self.send_header("Set-Cookie", f"kp_demo={cookie}; Path=/; HttpOnly; SameSite=Strict")
        self.end_headers()
        self.wfile.write(content)

    def valid(self):
        return self.headers.get("Host") == self.server.origin.removeprefix("http://")

    def session(self):
        cookies = SimpleCookie(self.headers.get("Cookie", ""))
        item = cookies.get("kp_demo")
        return item.value if item and item.value in self.server.sessions else None

    def do_GET(self):
        if not self.valid():
            return self.send_error(403)
        if self.path == "/":
            key = self.session() or secrets.token_urlsafe(32)
            self.server.sessions.add(key)
            return self.send((ROOT / "index.html").read_bytes(), "text/html", key)
        if self.path in ("/app.js", "/style.css"):
            return self.send((ROOT / self.path[1:]).read_bytes(),
                             "text/javascript" if self.path.endswith(".js") else "text/css")
        self.send_error(404)

    def do_POST(self):
        key = self.session()
        if not (self.valid() and key and self.path == "/api" and
                self.headers.get("Origin") == self.server.origin and
                self.headers.get_content_type() == "application/json"):
            return self.send_error(403)
        try:
            size = int(self.headers["Content-Length"])
            if not 0 < size <= 8192:
                raise ValueError
            data = json.loads(self.rfile.read(size))
            if data["op"] == "tick":
                raise ValueError
            result = request(self.server.db, hashlib.sha256(key.encode()).hexdigest(), data, self.server.clock())
        except (KeyError, ValueError, TypeError, AttributeError):
            return self.send_error(400)
        self.send(json.dumps(result).encode(), "application/json")


def schedule(server):
    """Run one reminder and renewal pass over local simulated households."""
    for key in server.sessions.copy():
        tenant = hashlib.sha256(key.encode()).hexdigest()
        now = server.clock()
        plan = request(server.db, tenant, {"op":"read"}, now)["plan"]
        if plan and plan["renew"] and plan["end"] - now <= 14 * 86400:
            try:
                request(server.db, tenant, {"op":"tick","period":plan["id"]}, now)
            except ValueError:
                # A concurrent change invalidated the period. Re-read on the next pass.
                continue


def serve(db, port=0):
    server = ThreadingHTTPServer(("127.0.0.1", port), Preview)
    server.db = db
    server.clock = lambda: int(time.time())
    server.sessions = set()
    server.origin = f"http://127.0.0.1:{server.server_port}"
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
