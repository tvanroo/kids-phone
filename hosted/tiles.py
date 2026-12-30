"""First-party slippy-map tile proxy with persistent on-disk cache and multi-provider failover."""
import asyncio
import os
from pathlib import Path
import re
import time
import urllib.request

PNG_MAGIC = b"\x89PNG\r\n\x1a\n"
TILE_PATH_RE = re.compile(r"^/api/tiles/(\d{1,2})/(\d{1,6})/(\d{1,6})\.png$")
CACHE_TTL_SECONDS = 14 * 86400
MAX_TILE_BYTES = 524_288
MAX_CACHED_TILES = 4000


def parse_tile_path(path: str) -> tuple[int, int, int] | None:
    m = TILE_PATH_RE.fullmatch(path)
    if not m:
        return None
    z, x, y = int(m.group(1)), int(m.group(2)), int(m.group(3))
    if not (3 <= z <= 18):
        return None
    limit = 1 << z
    if not (0 <= x < limit and 0 <= y < limit):
        return None
    return z, x, y


def fetch_upstream_tile(z: int, x: int, y: int, origin: str) -> bytes | None:
    sub = "abcd"[(x + y) & 3]
    ua = f"FamilyPhone/1.0 (+{origin})"
    ref = f"{origin}/"
    candidates = [
        f"https://{sub}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}.png",
        f"https://tile.openstreetmap.org/{z}/{x}/{y}.png",
    ]
    for url in candidates:
        try:
            req = urllib.request.Request(
                url,
                headers={
                    "User-Agent": ua,
                    "Referer": ref,
                    "Accept": "image/png,image/*;q=0.8",
                },
            )
            with urllib.request.urlopen(req, timeout=7) as resp:
                if getattr(resp, "status", 200) != 200:
                    continue
                body = resp.read(MAX_TILE_BYTES + 1)
            if not (64 <= len(body) <= MAX_TILE_BYTES):
                continue
            if not body.startswith(PNG_MAGIC):
                continue
            return body
        except Exception:
            continue
    return None


class TileProxy:
    def __init__(self, cache_dir: Path, origin: str, *, fetcher=None, clock=None):
        self.cache_dir = Path(cache_dir)
        self.cache_dir.mkdir(parents=True, exist_ok=True)
        self.origin = origin.rstrip("/")
        self.fetcher = fetcher or fetch_upstream_tile
        self.now_fn = clock or (lambda: int(time.time()))
        self._inflight: dict[tuple[int, int, int], asyncio.Future[bytes | None]] = {}
        self._writes_since_prune = 0

    def _file_for(self, z: int, x: int, y: int) -> Path:
        return self.cache_dir / f"{z}_{x}_{y}.png"

    def _read_cached(self, z: int, x: int, y: int) -> bytes | None:
        fp = self._file_for(z, x, y)
        try:
            st = fp.stat()
            if self.now_fn() - int(st.st_mtime) > CACHE_TTL_SECONDS:
                return None
            data = fp.read_bytes()
            if data.startswith(PNG_MAGIC):
                return data
        except OSError:
            pass
        return None

    def _write_cached(self, z: int, x: int, y: int, data: bytes) -> None:
        fp = self._file_for(z, x, y)
        tmp = self.cache_dir / f".{z}_{x}_{y}.{os.getpid()}.tmp"
        try:
            tmp.write_bytes(data)
            os.replace(tmp, fp)
            self._writes_since_prune += 1
            if self._writes_since_prune >= 200:
                self._writes_since_prune = 0
                self._prune_if_needed()
        except OSError:
            try:
                tmp.unlink(missing_ok=True)
            except OSError:
                pass

    def _prune_if_needed(self) -> None:
        try:
            entries = sorted(
                (p for p in self.cache_dir.glob("*.png") if p.is_file()),
                key=lambda p: p.stat().st_mtime,
            )
            excess = len(entries) - MAX_CACHED_TILES
            for p in entries[: max(0, excess)]:
                p.unlink(missing_ok=True)
        except OSError:
            pass

    async def get_tile(self, z: int, x: int, y: int) -> bytes | None:
        cached = self._read_cached(z, x, y)
        if cached is not None:
            return cached
        key = (z, x, y)
        fut = self._inflight.get(key)
        if fut is not None:
            return await asyncio.shield(fut)
        loop = asyncio.get_running_loop()
        fut = loop.create_future()
        self._inflight[key] = fut
        try:
            data = await asyncio.to_thread(self.fetcher, z, x, y, self.origin)
            if data and data.startswith(PNG_MAGIC):
                await asyncio.to_thread(self._write_cached, z, x, y, data)
            else:
                data = None
            fut.set_result(data)
            return data
        except Exception:
            fut.set_result(None)
            return None
        finally:
            self._inflight.pop(key, None)
