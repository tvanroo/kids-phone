"""Tenant-isolated cache of real Android application icons uploaded by paired child phones."""
import base64
from contextlib import closing
from pathlib import Path
import sqlite3

from custom_components.kids_phone.policy import valid_app_package

MAX_ICON_BYTES = 32768
MAX_BATCH_ICONS = 32
MAX_ICONS_PER_TENANT = 400
MAX_MISSING_REPORT = 64


def ensure_table(con: sqlite3.Connection) -> None:
    con.execute(
        """
        CREATE TABLE IF NOT EXISTS app_icons (
            tenant TEXT NOT NULL,
            pkg TEXT NOT NULL,
            mime TEXT NOT NULL,
            data BLOB NOT NULL,
            updated_at INTEGER NOT NULL,
            PRIMARY KEY (tenant, pkg)
        )
        """
    )


def detect_icon_mime(data: bytes) -> str | None:
    if not isinstance(data, (bytes, bytearray)) or not (16 <= len(data) <= MAX_ICON_BYTES):
        return None
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return "image/webp"
    if data[:8] == b"\x89PNG\r\n\x1a\n":
        return "image/png"
    return None


def decode_icon_payload(raw) -> tuple[str, bytes] | None:
    if not isinstance(raw, str):
        return None
    text = raw.strip()
    if not text or len(text) > (MAX_ICON_BYTES * 4 // 3) + 128:
        return None
    if text.startswith("data:") and ";base64," in text:
        text = text.split(";base64,", 1)[1]
    try:
        decoded = base64.b64decode(text, validate=True)
    except Exception:
        return None
    mime = detect_icon_mime(decoded)
    if mime is None:
        return None
    return mime, decoded


def ingest_icons(con: sqlite3.Connection, tenant: str, raw_icons, now: int) -> list[str]:
    ensure_table(con)
    if not isinstance(raw_icons, dict) or not tenant:
        return []
    saved: list[str] = []
    for pkg, raw_b64 in list(raw_icons.items())[:MAX_BATCH_ICONS]:
        if not isinstance(pkg, str) or not valid_app_package(pkg):
            continue
        parsed = decode_icon_payload(raw_b64)
        if parsed is None:
            continue
        mime, data = parsed
        con.execute(
            "INSERT OR REPLACE INTO app_icons (tenant, pkg, mime, data, updated_at) VALUES (?, ?, ?, ?, ?)",
            (tenant, pkg, mime, sqlite3.Binary(data), int(now)),
        )
        saved.append(pkg)
    if saved:
        total = con.execute("SELECT count(*) FROM app_icons WHERE tenant=?", (tenant,)).fetchone()[0]
        if total > MAX_ICONS_PER_TENANT:
            excess = total - MAX_ICONS_PER_TENANT
            con.execute(
                """
                DELETE FROM app_icons
                WHERE tenant=? AND pkg IN (
                    SELECT pkg FROM app_icons WHERE tenant=? ORDER BY updated_at ASC, pkg ASC LIMIT ?
                )
                """,
                (tenant, tenant, excess),
            )
    return sorted(saved)


def missing_packages(con: sqlite3.Connection, tenant: str, candidates) -> list[str]:
    ensure_table(con)
    if not tenant or not candidates:
        return []
    valid = {p for p in candidates if isinstance(p, str) and valid_app_package(p)}
    if not valid:
        return []
    present = {
        row[0]
        for row in con.execute("SELECT pkg FROM app_icons WHERE tenant=?", (tenant,)).fetchall()
    }
    return sorted(valid - present)[:MAX_MISSING_REPORT]


def available_packages(con: sqlite3.Connection, tenant: str) -> list[str]:
    ensure_table(con)
    if not tenant:
        return []
    return [
        row[0]
        for row in con.execute("SELECT pkg FROM app_icons WHERE tenant=? ORDER BY pkg", (tenant,)).fetchall()
    ]


def get_icon(db_path: Path, tenant: str, pkg: str) -> tuple[str, bytes] | None:
    if not tenant or not isinstance(pkg, str) or not valid_app_package(pkg):
        return None
    with closing(sqlite3.connect(db_path)) as con:
        ensure_table(con)
        row = con.execute(
            "SELECT mime, data FROM app_icons WHERE tenant=? AND pkg=?",
            (tenant, pkg),
        ).fetchone()
    if not row:
        return None
    return str(row[0]), bytes(row[1])
