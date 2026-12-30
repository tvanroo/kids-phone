"""Global self-updating repository of Android application icons observed across enrolled devices."""
import base64
from contextlib import closing
import hashlib
from pathlib import Path
import sqlite3

from custom_components.kids_phone.policy import valid_app_package

MAX_ICON_BYTES = 32768
MAX_BATCH_ICONS = 32
MAX_GLOBAL_ICONS = 25000
MAX_MISSING_REPORT = 64


def ensure_table(con: sqlite3.Connection) -> None:
    cols = {row[1] for row in con.execute("PRAGMA table_info(app_icons)").fetchall()}
    if cols and "tenant" in cols:
        con.execute(
            """
            CREATE TABLE IF NOT EXISTS app_icons_global (
                pkg TEXT PRIMARY KEY,
                mime TEXT NOT NULL,
                data BLOB NOT NULL,
                sha256 TEXT NOT NULL,
                version_code INTEGER NOT NULL DEFAULT 0,
                updated_at INTEGER NOT NULL
            )
            """
        )
        rows = con.execute(
            "SELECT pkg, mime, data, updated_at FROM app_icons ORDER BY updated_at ASC"
        ).fetchall()
        latest: dict[str, tuple[str, bytes, int]] = {}
        for pkg, mime, data, updated_at in rows:
            if isinstance(pkg, str) and valid_app_package(pkg) and data:
                latest[pkg] = (str(mime), bytes(data), int(updated_at or 0))
        for pkg, (mime, raw_bytes, updated_at) in latest.items():
            sha = hashlib.sha256(raw_bytes).hexdigest()
            con.execute(
                """
                INSERT OR REPLACE INTO app_icons_global (pkg, mime, data, sha256, version_code, updated_at)
                VALUES (?, ?, ?, ?, 0, ?)
                """,
                (pkg, mime, sqlite3.Binary(raw_bytes), sha, updated_at),
            )
        con.execute("DROP TABLE app_icons")
        con.execute("ALTER TABLE app_icons_global RENAME TO app_icons")
        return

    con.execute(
        """
        CREATE TABLE IF NOT EXISTS app_icons (
            pkg TEXT PRIMARY KEY,
            mime TEXT NOT NULL,
            data BLOB NOT NULL,
            sha256 TEXT NOT NULL,
            version_code INTEGER NOT NULL DEFAULT 0,
            updated_at INTEGER NOT NULL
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


def clean_observed_versions(raw) -> dict[str, int]:
    if not isinstance(raw, dict):
        return {}
    out: dict[str, int] = {}
    for pkg, ver in list(raw.items())[:250]:
        if (
            isinstance(pkg, str)
            and valid_app_package(pkg)
            and type(ver) is int
            and 0 < ver <= 2_147_483_647_000_000
        ):
            out[pkg] = ver
    return out


def ingest_icons(
    con: sqlite3.Connection,
    raw_icons,
    now: int,
    raw_versions=None,
) -> list[str]:
    ensure_table(con)
    if not isinstance(raw_icons, dict):
        return []
    versions = clean_observed_versions(raw_versions)
    saved: list[str] = []
    for pkg, raw_b64 in list(raw_icons.items())[:MAX_BATCH_ICONS]:
        if not isinstance(pkg, str) or not valid_app_package(pkg):
            continue
        parsed = decode_icon_payload(raw_b64)
        if parsed is None:
            continue
        mime, data = parsed
        incoming_ver = versions.get(pkg, 0)
        existing = con.execute(
            "SELECT version_code, sha256 FROM app_icons WHERE pkg=?",
            (pkg,),
        ).fetchone()
        if existing is not None:
            stored_ver = int(existing[0] or 0)
            if stored_ver > 0 and 0 < incoming_ver < stored_ver:
                # Never overwrite a newer version's icon with an older app build.
                continue
            effective_ver = max(stored_ver, incoming_ver)
        else:
            effective_ver = incoming_ver
        sha = hashlib.sha256(data).hexdigest()
        con.execute(
            """
            INSERT OR REPLACE INTO app_icons (pkg, mime, data, sha256, version_code, updated_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (pkg, mime, sqlite3.Binary(data), sha, effective_ver, int(now)),
        )
        saved.append(pkg)
    if saved:
        total = con.execute("SELECT count(*) FROM app_icons").fetchone()[0]
        if total > MAX_GLOBAL_ICONS:
            excess = total - MAX_GLOBAL_ICONS
            con.execute(
                """
                DELETE FROM app_icons
                WHERE pkg IN (
                    SELECT pkg FROM app_icons ORDER BY updated_at ASC, pkg ASC LIMIT ?
                )
                """,
                (excess,),
            )
    return sorted(saved)


def needed_packages(
    con: sqlite3.Connection,
    candidates,
    raw_versions=None,
) -> list[str]:
    """Return packages that are missing globally or have a newer version observed on this device."""
    ensure_table(con)
    if not candidates:
        return []
    valid = {p for p in candidates if isinstance(p, str) and valid_app_package(p)}
    if not valid:
        return []
    versions = clean_observed_versions(raw_versions)
    placeholders = ",".join("?" for _ in valid)
    stored = {
        row[0]: int(row[1] or 0)
        for row in con.execute(
            f"SELECT pkg, version_code FROM app_icons WHERE pkg IN ({placeholders})",
            tuple(valid),
        ).fetchall()
    }
    needed: list[str] = []
    for pkg in sorted(valid):
        if pkg not in stored:
            needed.append(pkg)
        else:
            obs_ver = versions.get(pkg, 0)
            cur_ver = stored[pkg]
            if obs_ver > 0 and (cur_ver == 0 or obs_ver > cur_ver):
                needed.append(pkg)
    return needed[:MAX_MISSING_REPORT]


def digests_for_packages(con: sqlite3.Connection, candidates) -> dict[str, str]:
    ensure_table(con)
    if not candidates:
        return {}
    valid = sorted({p for p in candidates if isinstance(p, str) and valid_app_package(p)})
    if not valid:
        return {}
    out: dict[str, str] = {}
    for i in range(0, len(valid), 200):
        chunk = valid[i : i + 200]
        placeholders = ",".join("?" for _ in chunk)
        for pkg, sha in con.execute(
            f"SELECT pkg, sha256 FROM app_icons WHERE pkg IN ({placeholders})",
            tuple(chunk),
        ).fetchall():
            out[str(pkg)] = str(sha)[:10]
    return out


def get_icon(db_path: Path, pkg: str) -> tuple[str, bytes, str] | None:
    if not isinstance(pkg, str) or not valid_app_package(pkg):
        return None
    with closing(sqlite3.connect(db_path)) as con:
        ensure_table(con)
        row = con.execute(
            "SELECT mime, data, sha256 FROM app_icons WHERE pkg=?",
            (pkg,),
        ).fetchone()
    if not row:
        return None
    return str(row[0]), bytes(row[1]), str(row[2])[:16]
