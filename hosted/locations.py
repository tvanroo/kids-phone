"""Durable SQLite storage and timeline queries for child phone GPS movement history."""
from datetime import datetime, timezone
import math
import secrets
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

RETENTION_SECONDS = 90 * 86400
MAX_INGEST_BATCH = 120
SCHOOL_ALERT_STALE_SECONDS = 1800
SCHOOL_ALERT_COOLDOWN_SECONDS = 1800
SCHOOL_ALERT_RETENTION_SECONDS = 86400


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
        CREATE TABLE IF NOT EXISTS school_alerts (
            id TEXT PRIMARY KEY,
            tenant TEXT NOT NULL,
            child TEXT NOT NULL,
            device TEXT NOT NULL,
            state TEXT NOT NULL,
            window_key TEXT NOT NULL,
            school_label TEXT NOT NULL DEFAULT '',
            triggered_at INTEGER NOT NULL,
            returned_at INTEGER,
            lat REAL NOT NULL,
            lon REAL NOT NULL,
            acc INTEGER NOT NULL DEFAULT 0,
            distance_meters INTEGER NOT NULL DEFAULT 0,
            dismissed_by TEXT NOT NULL DEFAULT '',
            dismissed_at INTEGER
        );
        CREATE INDEX IF NOT EXISTS idx_school_alerts_tenant_at ON school_alerts (tenant, triggered_at);
        CREATE INDEX IF NOT EXISTS idx_school_alerts_lookup ON school_alerts (tenant, child, window_key);
        """
    )


def haversine_meters(lat1: float, lon1: float, lat2: float, lon2: float) -> float:
    earth_r = 6_371_000.0
    p1 = math.radians(lat1)
    p2 = math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp * 0.5) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl * 0.5) ** 2
    return 2.0 * earth_r * math.asin(min(1.0, math.sqrt(a)))


def _resolve_tz(home: dict):
    tz_name = str((home.get("preferences") or {}).get("timezone") or "").strip()
    if tz_name:
        try:
            return ZoneInfo(tz_name)
        except (ZoneInfoNotFoundError, ValueError):
            pass
    return timezone.utc


def _parse_hhmm(value) -> tuple[int, int] | None:
    if not isinstance(value, str) or len(value) != 5 or value[2] != ":":
        return None
    try:
        h = int(value[:2])
        m = int(value[3:])
    except ValueError:
        return None
    if 0 <= h <= 23 and 0 <= m <= 59:
        return h, m
    return None


def _active_school_window(home: dict, child: str, pt_at: int, tz) -> tuple[str, int, int] | None:
    from .service import default_weekly_policies

    child_rec = (home.get("children") or {}).get(child)
    if not isinstance(child_rec, dict):
        return None
    policies = (home.get("weeklyPolicies") or {}).get(child)
    if not policies:
        prof = (home.get("profiles") or {}).get(child_rec.get("profile")) or {}
        eff_apps = (child_rec.get("overrides") or {}).get("apps", prof.get("apps", {}))
        policies = default_weekly_policies(eff_apps)
    school_pol = next(
        (p for p in policies if not p.get("isDefault") and p.get("id") == "school"),
        None,
    )
    if school_pol is None:
        school_pol = next(
            (p for p in policies if not p.get("isDefault") and "school" in str(p.get("name") or "").lower()),
            None,
        )
    if not school_pol:
        return None

    local_dt = datetime.fromtimestamp(pt_at, tz)
    # weeklyPolicies uses JS weekday numbering: 0=Sun, 1=Mon, ..., 6=Sat.
    js_day = (local_dt.weekday() + 1) % 7
    prev_js_day = (js_day + 6) % 7
    cur_min = local_dt.hour * 60 + local_dt.minute

    for win in school_pol.get("windows") or []:
        if not isinstance(win, dict):
            continue
        days = win.get("days") or []
        start_hm = _parse_hhmm(win.get("start"))
        end_hm = _parse_hhmm(win.get("end"))
        if start_hm is None or end_hm is None or not days:
            continue
        start_min = start_hm[0] * 60 + start_hm[1]
        end_min = end_hm[0] * 60 + end_hm[1]
        if start_min == end_min:
            continue
        if start_min < end_min:
            if js_day in days and start_min <= cur_min < end_min:
                win_start_dt = local_dt.replace(hour=start_hm[0], minute=start_hm[1], second=0, microsecond=0)
                win_end_dt = local_dt.replace(hour=end_hm[0], minute=end_hm[1], second=0, microsecond=0)
                key = f"{child}:{win_start_dt.strftime('%Y-%m-%d')}:{win['start']}"
                return key, int(win_start_dt.timestamp()), int(win_end_dt.timestamp())
        else:
            from datetime import timedelta

            if js_day in days and cur_min >= start_min:
                win_start_dt = local_dt.replace(hour=start_hm[0], minute=start_hm[1], second=0, microsecond=0)
                win_end_dt = (local_dt + timedelta(days=1)).replace(hour=end_hm[0], minute=end_hm[1], second=0, microsecond=0)
                key = f"{child}:{win_start_dt.strftime('%Y-%m-%d')}:{win['start']}"
                return key, int(win_start_dt.timestamp()), int(win_end_dt.timestamp())
            if prev_js_day in days and cur_min < end_min:
                win_start_dt = (local_dt - timedelta(days=1)).replace(hour=start_hm[0], minute=start_hm[1], second=0, microsecond=0)
                win_end_dt = local_dt.replace(hour=end_hm[0], minute=end_hm[1], second=0, microsecond=0)
                key = f"{child}:{win_start_dt.strftime('%Y-%m-%d')}:{win['start']}"
                return key, int(win_start_dt.timestamp()), int(win_end_dt.timestamp())
    return None


def _has_active_exception_or_break(home: dict, child: str, pt_at: int, tz) -> bool:
    devices = home.get("devices") or {}
    for req in (home.get("requests") or {}).values():
        if not isinstance(req, dict):
            continue
        if req.get("kind") != "schedule" or req.get("state") != "approved":
            continue
        dev = devices.get(req.get("device"))
        if not dev or not dev.get("confirmed") or dev.get("child") != child:
            continue
        approved_at = req.get("approvedAt", 0)
        until = req.get("until", 0)
        if isinstance(approved_at, int) and isinstance(until, int) and approved_at <= pt_at < until:
            return True

    child_rec = (home.get("children") or {}).get(child)
    if not isinstance(child_rec, dict):
        return False
    prof = (home.get("profiles") or {}).get(child_rec.get("profile")) or {}
    ovr = child_rec.get("overrides") or {}
    breaks = ovr["breaks"] if "breaks" in ovr else prof.get("breaks", [])
    if not isinstance(breaks, list) or not breaks:
        return False
    local_dt = datetime.fromtimestamp(pt_at, tz)
    # policy.py validate_breaks uses ISO weekday numbering: 1=Mon..7=Sun.
    iso_day = local_dt.isoweekday()
    cur_min = local_dt.hour * 60 + local_dt.minute
    for rule in breaks:
        if not isinstance(rule, dict):
            continue
        days = rule.get("days") or []
        start_hm = _parse_hhmm(rule.get("start"))
        end_hm = _parse_hhmm(rule.get("end"))
        if start_hm is None or end_hm is None or iso_day not in days:
            continue
        if (start_hm[0] * 60 + start_hm[1]) <= cur_min < (end_hm[0] * 60 + end_hm[1]):
            return True
    return False


def _serialize_school_alert(row) -> dict:
    return {
        "id": row[0],
        "child": row[2],
        "device": row[3],
        "state": row[4],
        "windowKey": row[5],
        "schoolLabel": row[6],
        "triggeredAt": row[7],
        "returnedAt": row[8],
        "lat": row[9],
        "lon": row[10],
        "acc": row[11],
        "distanceMeters": row[12],
        "dismissedBy": row[13],
        "dismissedAt": row[14],
    }


def evaluate_school_alert(con, tenant: str, home: dict, child: str, device: str, raw_points, now: int) -> dict | None:
    if not isinstance(raw_points, list) or not raw_points or not tenant or not child or not device:
        return None
    ensure_table(con)
    zone = (home.get("schoolZones") or {}).get(child)
    if not isinstance(zone, dict) or zone.get("enabled") is not True:
        return None
    school_lat = zone.get("lat")
    school_lon = zone.get("lon")
    if not _valid_coord(school_lat, school_lon):
        return None
    school_lat_f = float(school_lat)
    school_lon_f = float(school_lon)
    radius_m = int(zone.get("radiusMeters", 250))
    grace_min = int(zone.get("graceMinutes", 10))
    school_label = str(zone.get("label") or "School").strip()[:64] or "School"
    max_acc = max(150, radius_m)
    min_at = now - SCHOOL_ALERT_STALE_SECONDS
    max_at = now + 300

    points = []
    for item in raw_points[:MAX_INGEST_BATCH]:
        if isinstance(item, dict):
            at, lat, lon, acc = item.get("at"), item.get("lat"), item.get("lon"), item.get("acc", 0)
        elif isinstance(item, (list, tuple)) and len(item) >= 3:
            at, lat, lon = item[0], item[1], item[2]
            acc = item[3] if len(item) > 3 else 0
        else:
            continue
        if type(at) is not int or not (min_at <= at <= max_at):
            continue
        if not _valid_coord(lat, lon):
            continue
        clean_acc = int(acc) if isinstance(acc, (int, float)) and not isinstance(acc, bool) else 0
        clean_acc = max(0, min(5000, clean_acc))
        if clean_acc > max_acc:
            continue
        points.append((at, float(lat), float(lon), clean_acc))

    if not points:
        return None
    points.sort(key=lambda p: p[0])
    tz = _resolve_tz(home)
    latest_result = None

    for pt_at, pt_lat, pt_lon, pt_acc in points:
        win = _active_school_window(home, child, pt_at, tz)
        if win is None:
            continue
        if _has_active_exception_or_break(home, child, pt_at, tz):
            continue
        window_key, win_start_ts, _ = win
        raw_dist = haversine_meters(pt_lat, pt_lon, school_lat_f, school_lon_f)
        acc_buffer = min(float(pt_acc), float(radius_m) * 0.5)
        is_outside = (raw_dist - acc_buffer) > float(radius_m)
        is_inside = raw_dist <= float(radius_m)

        existing = con.execute(
            """
            SELECT id, tenant, child, device, state, window_key, school_label,
                   triggered_at, returned_at, lat, lon, acc, distance_meters,
                   dismissed_by, dismissed_at
            FROM school_alerts
            WHERE tenant=? AND child=? AND window_key=?
            ORDER BY triggered_at DESC, rowid DESC
            LIMIT 1
            """,
            (tenant, child, window_key),
        ).fetchone()

        if is_inside:
            if existing and existing[4] == "active":
                con.execute(
                    "UPDATE school_alerts SET state='resolved', returned_at=? WHERE id=? AND tenant=?",
                    (pt_at, existing[0], tenant),
                )
            continue

        if not is_outside:
            # Ambiguous band inside accuracy buffer; avoid false positives or premature resolution.
            continue

        prior_rows = con.execute(
            """
            SELECT at, lat, lon
            FROM location_points
            WHERE tenant=? AND child=? AND at>=? AND at<? AND acc<=?
            ORDER BY at DESC
            """,
            (tenant, child, win_start_ts, pt_at, max_acc),
        ).fetchall()
        last_inside_at = None
        for p_at, p_lat, p_lon in prior_rows:
            if haversine_meters(float(p_lat), float(p_lon), school_lat_f, school_lon_f) <= float(radius_m):
                last_inside_at = int(p_at)
                break

        # Apply grace window unless we already observed the child inside campus during this school window.
        if last_inside_at is None and pt_at < win_start_ts + grace_min * 60:
            continue

        if existing:
            ex_state = existing[4]
            ex_returned = existing[8]
            ex_dismissed = existing[14]
            if ex_state == "active":
                con.execute(
                    """
                    UPDATE school_alerts
                    SET device=?, school_label=?, lat=?, lon=?, acc=?, distance_meters=?
                    WHERE id=? AND tenant=?
                    """,
                    (
                        device,
                        school_label,
                        round(pt_lat, 6),
                        round(pt_lon, 6),
                        pt_acc,
                        int(round(raw_dist)),
                        existing[0],
                        tenant,
                    ),
                )
                updated = con.execute(
                    """
                    SELECT id, tenant, child, device, state, window_key, school_label,
                           triggered_at, returned_at, lat, lon, acc, distance_meters,
                           dismissed_by, dismissed_at
                    FROM school_alerts WHERE id=? AND tenant=?
                    """,
                    (existing[0], tenant),
                ).fetchone()
                latest_result = _serialize_school_alert(updated)
                continue
            if ex_state == "dismissed":
                can_realert = (
                    last_inside_at is not None
                    and ex_dismissed is not None
                    and last_inside_at > int(ex_dismissed)
                    and (pt_at - int(ex_dismissed)) >= SCHOOL_ALERT_COOLDOWN_SECONDS
                )
                if not can_realert:
                    continue
            if ex_state == "resolved":
                can_realert = (
                    last_inside_at is not None
                    and ex_returned is not None
                    and last_inside_at >= int(ex_returned)
                )
                if not can_realert:
                    continue

        alert_id = "sa-" + secrets.token_hex(8)
        row = (
            alert_id,
            tenant,
            child,
            device,
            "active",
            window_key,
            school_label,
            pt_at,
            None,
            round(pt_lat, 6),
            round(pt_lon, 6),
            pt_acc,
            int(round(raw_dist)),
            "",
            None,
        )
        con.execute(
            """
            INSERT INTO school_alerts (
                id, tenant, child, device, state, window_key, school_label,
                triggered_at, returned_at, lat, lon, acc, distance_meters,
                dismissed_by, dismissed_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """,
            row,
        )
        latest_result = _serialize_school_alert(row)

    return latest_result


def recent_school_alerts(con, tenant: str, home: dict, now: int) -> list[dict]:
    ensure_table(con)
    children = home.get("children") or {}
    if not children:
        return []
    cutoff = now - SCHOOL_ALERT_RETENTION_SECONDS
    rows = con.execute(
        """
        SELECT id, tenant, child, device, state, window_key, school_label,
               triggered_at, returned_at, lat, lon, acc, distance_meters,
               dismissed_by, dismissed_at
        FROM school_alerts
        WHERE tenant=? AND (state='active' OR triggered_at>=?)
        ORDER BY CASE WHEN state='active' THEN 0 ELSE 1 END, triggered_at DESC
        LIMIT 40
        """,
        (tenant, cutoff),
    ).fetchall()
    return [_serialize_school_alert(r) for r in rows if r[2] in children]


def dismiss_school_alert(con, tenant: str, alert_id: str, actor: str, now: int) -> dict | None:
    ensure_table(con)
    row = con.execute(
        """
        SELECT id, tenant, child, device, state, window_key, school_label,
               triggered_at, returned_at, lat, lon, acc, distance_meters,
               dismissed_by, dismissed_at
        FROM school_alerts
        WHERE id=? AND tenant=?
        """,
        (alert_id, tenant),
    ).fetchone()
    if not row:
        return None
    if row[4] != "dismissed":
        con.execute(
            "UPDATE school_alerts SET state='dismissed', dismissed_by=?, dismissed_at=? WHERE id=? AND tenant=?",
            (actor, now, alert_id, tenant),
        )
        row = con.execute(
            """
            SELECT id, tenant, child, device, state, window_key, school_label,
                   triggered_at, returned_at, lat, lon, acc, distance_meters,
                   dismissed_by, dismissed_at
            FROM school_alerts
            WHERE id=? AND tenant=?
            """,
            (alert_id, tenant),
        ).fetchone()
    return _serialize_school_alert(row)


def resolve_active_alerts_for_child(con, tenant: str, child: str, now: int) -> None:
    if not tenant or not child:
        return
    ensure_table(con)
    con.execute(
        "UPDATE school_alerts SET state='resolved', returned_at=? WHERE tenant=? AND child=? AND state='active'",
        (now, tenant, child),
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
        con.execute("DELETE FROM school_alerts WHERE tenant=? AND child=?", (tenant, old_child))
    elif new_child != old_child:
        con.execute("UPDATE location_points SET child=? WHERE tenant=? AND child=?", (new_child, tenant, old_child))
        con.execute("UPDATE school_alerts SET child=? WHERE tenant=? AND child=?", (new_child, tenant, old_child))
