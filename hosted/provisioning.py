"""Android 6-tap Welcome-screen Device Owner QR provisioning payload and SVG renderer."""
from __future__ import annotations

import base64
import hashlib
import io
import json
import os
from pathlib import Path
import threading

import segno

ADMIN_COMPONENT = "app.familyphone/org.kidsphone.agent.Admin"
DOWNLOAD_PATH = "/download/familyphone.apk"
DEFAULT_APK_PATH = Path("/var/lib/kids-phone/familyphone.apk")

_cache_lock = threading.Lock()
_checksum_cache: dict[tuple[str, int, int], str] = {}
_svg_cache: dict[tuple[str, str], bytes] = {}


def resolve_apk_path(explicit: Path | None = None, env=None) -> Path:
    if explicit is not None:
        return Path(explicit)
    source = os.environ if env is None else env
    raw = (source.get("KIDS_PHONE_APK_PATH") or "").strip()
    return Path(raw) if raw else DEFAULT_APK_PATH


def apk_available(apk_path: Path) -> bool:
    try:
        st = apk_path.stat()
    except OSError:
        return False
    return apk_path.is_file() and st.st_size >= 1024


def apk_sha256_b64url(apk_path: Path) -> str:
    st = apk_path.stat()
    key = (str(apk_path), st.st_mtime_ns, st.st_size)
    with _cache_lock:
        cached = _checksum_cache.get(key)
        if cached:
            return cached

    digest = hashlib.sha256()
    with open(apk_path, "rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            digest.update(chunk)
    encoded = base64.urlsafe_b64encode(digest.digest()).rstrip(b"=").decode("ascii")
    with _cache_lock:
        _checksum_cache.clear()
        _checksum_cache[key] = encoded
    return encoded


def build_provisioning_payload(origin: str, apk_path: Path) -> dict | None:
    if not apk_available(apk_path):
        return None
    clean_origin = origin.rstrip("/")
    return {
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME": ADMIN_COMPONENT,
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION": f"{clean_origin}{DOWNLOAD_PATH}",
        "android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM": apk_sha256_b64url(apk_path),
        "android.app.extra.PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED": True,
    }


def render_provisioning_qr_svg(origin: str, apk_path: Path) -> bytes | None:
    payload = build_provisioning_payload(origin, apk_path)
    if payload is None:
        return None
    checksum = payload["android.app.extra.PROVISIONING_DEVICE_ADMIN_PACKAGE_CHECKSUM"]
    cache_key = (origin.rstrip("/"), checksum)
    with _cache_lock:
        cached = _svg_cache.get(cache_key)
        if cached is not None:
            return cached

    raw_json = json.dumps(payload, separators=(",", ":"))
    qr = segno.make(raw_json, error="l")
    buf = io.BytesIO()
    qr.save(buf, kind="svg", scale=5, border=2, dark="#141d1c", light="#ffffff")
    svg_bytes = buf.getvalue()
    with _cache_lock:
        _svg_cache.clear()
        _svg_cache[cache_key] = svg_bytes
    return svg_bytes
