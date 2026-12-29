"""Durable SQLite storage and timeline queries for child phone GPS movement history."""
import math

RETENTION_SECONDS = 90 * 86400
MAX_INGEST_BATCH = 120


def ensure_table(con) -> None:
    con.executescript(
        """
        CREATE TABLE IF NOT EXISTS location_points (
            tenant TEXT NOT NULL,
            child TEXT NOT NULL,
            device TEXT NOT NULL,
            at INTEGER NOT NULL,
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            acc INTEGER NOT NULL DEFAULT 0,
            speed REAL NOT NULL DEFAULT 0,
            battery INTEGER NOT NULL DEFAULT -1,
            PRIMARY KEY (tenant, device, at)
        );
        CREATE INDEX IF NOT EXISTS idx_location_tenant_at ON location_points (tenant, at);
        """
    )


def _valid_coord(lat, lon) -> bool:
    if not isinstance(lat, (int, float)) or isinstance(lat, bool):
        return False
    if not isinstance(lon, (int, float)) or isinstance(lon, bool):
        return False
    if not (math.isfinite(lat) and math.isfinite(lon)):
        return False
    if not (-90.0 <= float(lat) <= 90.0 and -180.0 <= float(lon) <= 180.0):
        return False
    if abs(float(lat)) < 1e-5 and abs(float(lon)) < 1e-5:
        return False
    return True


def ingest_points(con, tenant: str, child: str, device: str, raw_points, now: int) -> int:
    if not isinstance(raw_points, list) or not raw_points or not tenant or not child or not device:
        return 0
    ensure_table(con)
    min_at = now - RETENTION_SECONDS
    max_allowed_at = now + 300
    rows = []
    max_seen_at = 0
    for item in raw_points[:MAX_INGEST_BATCH]:
        if isinstance(item, dict):
            at = item.get("at")
            lat = item.get("lat")
            lon = item.get("lon")
            acc = item.get("acc", 0)
            speed = item.get("speed", 0.0)
            battery = item.get("battery", -1)
        elif isinstance(item, (list, tuple)) and len(item) >= 3:
            at, lat, lon = item[0], item[1], item[2]
            acc = item[3] if len(item) > 3 else 0
            speed = item[4] if len(item) > 4 else 0.0
            battery = item[5] if len(item) > 5 else -1
        else:
            continue
        if type(at) is not int or not (min_at <= at <= max_allowed_at):
            if type(at) is int and 0 < at < min_at:
                max_seen_at = max(max_seen_at, at)
            continue
        if not _valid_coord(lat, lon):
            continue
        clean_acc = int(acc) if isinstance(acc, (int, float)) and not isinstance(acc, bool) else 0
        clean_acc = max(0, min(5000, clean_acc))
        clean_speed = float(speed) if isinstance(speed, (int, float)) and not isinstance(speed, bool) and math.isfinite(speed) else 0.0
        clean_speed = round(max(0.0, min(150.0, clean_speed)), 2)
        clean_bat = int(battery) if isinstance(battery, (int, float)) and not isinstance(battery, bool) else -1
        if not (0 <= clean_bat <= 100):
            clean_bat = -1
        rows.append((tenant, child, device, at, round(float(lat), 6), round(float(lon), 6), clean_acc, clean_speed, clean_bat))
        max_seen_at = max(max_seen_at, at)
    if rows:
        con.executemany(
            "INSERT OR REPLACE INTO location_points (tenant, child, device, at, lat, lon, acc, speed, battery) "
            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
            rows,
        )
        con.execute("DELETE FROM location_points WHERE tenant=? AND at<?", (tenant, min_at))
    return max_seen_at


def latest_by_child(con, tenant: str, home: dict) -> dict:
    ensure_table(con)
    children = home.get("children") or {}
    if not children:
        return {}
    devices = home.get("devices") or {}
    rows = con.execute(
        """
        SELECT lp.child, lp.device, lp.at, lp.lat, lp.lon, lp.acc, lp.speed, lp.battery
        FROM location_points lp
        JOIN (
            SELECT child, MAX(at) AS max_at
            FROM location_points
            WHERE tenant=?
            GROUP BY child
        ) latest
          ON lp.child = latest.child AND lp.at = latest.max_at
        WHERE lp.tenant=?
        """,
        (tenant, tenant),
    ).fetchall()
    out = {}
    for child, dev_id, at, lat, lon, acc, speed, battery in rows:
        if child not in children:
            continue
        model = (devices.get(dev_id) or {}).get("model") or ""
        out[child] = {
            "lat": lat,
            "lon": lon,
            "at": at,
            "acc": acc,
            "speed": speed,
            "battery": battery,
            "device": dev_id,
            "model": model,
        }
    return out


def query_history(con, tenant: str, home: dict, start_at: int, end_at: int, max_per_child: int = 1200) -> dict:
    ensure_table(con)
    children = home.get("children") or {}
    if not children or end_at < start_at:
        return {}
    rows = con.execute(
        """
        SELECT child, at, lat, lon, acc, speed, battery
        FROM location_points
        WHERE tenant=? AND at>=? AND at<=?
        ORDER BY at ASC
        """,
        (tenant, start_at, end_at),
    ).fetchall()
    by_child: dict[str, list] = {}
    for child, at, lat, lon, acc, speed, battery in rows:
        if child not in children:
            continue
        by_child.setdefault(child, []).append([at, lat, lon, acc, speed, battery])
    out = {}
    for child, pts in by_child.items():
        if len(pts) <= max_per_child or max_per_child < 4:
            out[child] = pts
        else:
            step = (len(pts) - 1) / float(max_per_child - 1)
            sampled = [pts[min(len(pts) - 1, int(round(i * step)))] for i in range(max_per_child - 1)]
            sampled.append(pts[-1])
            out[child] = sampled
    return out


def rename_or_delete_child(con, tenant: str, old_child: str, new_child: str | None) -> None:
    if not tenant or not old_child:
        return
    ensure_table(con)
    if new_child is None:
        con.execute("DELETE FROM location_points WHERE tenant=? AND child=?", (tenant, old_child))
    elif new_child != old_child:
        con.execute("UPDATE location_points SET child=? WHERE tenant=? AND child=?", (new_child, tenant, old_child))
