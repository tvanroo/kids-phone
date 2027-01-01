"""Loopback staging service. All receipts and notifications are simulated."""
from calendar import isleap
from datetime import datetime, timezone
import json
import re
from . import app_icons, phones, family, locations, studio
import secrets
import sqlite3
from contextlib import closing

from custom_components.kids_phone.policy import (
    APK_RIGHTS, Household, initial, require, PRESETS, REVIEW_RIGHTS, digest, validate_portable_overrides,
)

DAY = 86400
TRIAL_DAYS = 14
MONTHLY = 299
ANNUAL = 1999
WEEKLY_POLICY_COLORS = ("teal", "amber", "blue", "purple", "slate")
_TIME_RE = re.compile(r"^(?:[01]\d|2[0-3]):[0-5]\d$")
_POLICY_ID_RE = re.compile(r"^[a-z0-9_-]{1,32}$")
_STARTER_EVERYDAY_APPS = (
    "com.samsung.android.dialer",
    "com.google.android.dialer",
    "com.samsung.android.messaging",
    "com.google.android.apps.messaging",
    "com.sec.android.app.clockpackage",
    "com.google.android.deskclock",
    "com.sec.android.app.popupcalculator",
    "com.google.android.calculator",
    "com.sec.android.app.camera",
    "com.google.android.GoogleCamera",
    "com.sec.android.gallery3d",
    "com.google.android.apps.photos",
)
_STARTER_SCHOOL_APPS = (
    "com.samsung.android.dialer",
    "com.google.android.dialer",
    "com.sec.android.app.clockpackage",
    "com.google.android.deskclock",
    "com.sec.android.app.popupcalculator",
    "com.google.android.calculator",
)
_STARTER_BEDTIME_APPS = (
    "com.sec.android.app.clockpackage",
    "com.google.android.deskclock",
    "com.samsung.android.dialer",
    "com.google.android.dialer",
)
_OEM_ALIAS_GROUPS = (
    ("com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"),
    ("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.messaging"),
    ("com.google.android.deskclock", "com.sec.android.app.clockpackage", "com.android.deskclock"),
    ("com.google.android.calculator", "com.sec.android.app.popupcalculator", "com.android.calculator2"),
    ("com.google.android.contacts", "com.samsung.android.app.contacts", "com.android.contacts"),
    ("com.google.android.calendar", "com.samsung.android.calendar", "com.android.calendar"),
    ("com.google.android.GoogleCamera", "com.sec.android.app.camera", "com.android.camera2"),
    ("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.android.gallery3d"),
)


def _child_installed_packages(home, child_name: str) -> set[str]:
    pkgs: set[str] = set()
    for rec in (home.get("devices") or {}).values():
        if rec.get("child") == child_name and rec.get("confirmed") and not rec.get("rollbackDetected"):
            pkgs.update((rec.get("installedApps") or {}).keys())
    return pkgs


def _adapt_apps_for_child(home, target_child: str, apps: list[str]) -> list[str]:
    target_installed = _child_installed_packages(home, target_child)
    if not target_installed:
        return list(apps)
    out: list[str] = []
    seen: set[str] = set()
    for pkg in apps:
        if pkg in target_installed:
            if pkg not in seen:
                seen.add(pkg)
                out.append(pkg)
            continue
        group = next((g for g in _OEM_ALIAS_GROUPS if pkg in g), None)
        if group is not None:
            installed_alts = [alt for alt in group if alt in target_installed]
            if installed_alts:
                for alt in installed_alts:
                    if alt not in seen:
                        seen.add(alt)
                        out.append(alt)
                continue
        if pkg not in seen:
            seen.add(pkg)
            out.append(pkg)
    return out[:80]


def default_weekly_policies(approved_apps=None):
    """Three built-in, ready-to-use policies: Everyday (default), School Hours, and Bedtime."""
    allowed = set(_STARTER_EVERYDAY_APPS)
    if isinstance(approved_apps, dict):
        for pkg, mode in approved_apps.items():
            if mode == "allow" and isinstance(pkg, str):
                allowed.add(pkg)
    return [
        {
            "id": "everyday",
            "name": "Everyday",
            "color": "teal",
            "isDefault": True,
            "apps": sorted(allowed)[:80],
            "windows": [],
        },
        {
            "id": "school",
            "name": "School Hours",
            "color": "amber",
            "isDefault": False,
            "apps": list(_STARTER_SCHOOL_APPS),
            "windows": [{"days": [1, 2, 3, 4, 5], "start": "08:00", "end": "15:00"}],
        },
        {
            "id": "bedtime",
            "name": "Bedtime",
            "color": "slate",
            "isDefault": False,
            "apps": list(_STARTER_BEDTIME_APPS),
            "windows": [
                {"days": [0, 1, 2, 3, 4], "start": "20:30", "end": "07:00"},
                {"days": [5, 6], "start": "21:30", "end": "08:00"},
            ],
        },
    ]


def validate_weekly_policies(policies):
    from custom_components.kids_phone.policy import valid_app_package
    require(isinstance(policies, list) and 1 <= len(policies) <= 8)
    cleaned = []
    seen_ids = set()
    default_count = 0
    for item in policies:
        require(isinstance(item, dict))
        pid = item.get("id")
        name = item.get("name")
        color = item.get("color", "teal")
        is_default = item.get("isDefault", False)
        apps = item.get("apps", [])
        windows = item.get("windows", [])
        require(isinstance(pid, str) and _POLICY_ID_RE.fullmatch(pid) is not None and pid not in seen_ids)
        seen_ids.add(pid)
        require(isinstance(name, str) and 1 <= len(name.strip()) <= 40)
        require(color in WEEKLY_POLICY_COLORS)
        require(type(is_default) is bool)
        if is_default:
            default_count += 1
        require(isinstance(apps, list) and len(apps) <= 80)
        clean_apps = []
        seen_apps = set()
        for pkg in apps:
            require(isinstance(pkg, str) and valid_app_package(pkg))
            if pkg not in seen_apps:
                seen_apps.add(pkg)
                clean_apps.append(pkg)
        require(isinstance(windows, list) and len(windows) <= 14)
        clean_windows = []
        for win in windows:
            require(isinstance(win, dict))
            days = win.get("days", [])
            start = win.get("start")
            end = win.get("end")
            require(isinstance(days, list) and 1 <= len(days) <= 7)
            clean_days = sorted({d for d in days if type(d) is int and 0 <= d <= 6})
            require(len(clean_days) == len(set(days)) and len(clean_days) == len(days))
            require(isinstance(start, str) and _TIME_RE.fullmatch(start) is not None)
            require(isinstance(end, str) and _TIME_RE.fullmatch(end) is not None)
            require(start != end)
            clean_windows.append({"days": clean_days, "start": start, "end": end})
        cleaned.append(
            {
                "id": pid,
                "name": name.strip(),
                "color": color,
                "isDefault": is_default,
                "apps": clean_apps,
                "windows": clean_windows,
            }
        )
    require(default_count == 1)
    return cleaned


def month_anniversary(start):
    date = datetime.fromtimestamp(start, timezone.utc)
    year = date.year + (1 if date.month == 12 else 0)
    month = 1 if date.month == 12 else date.month + 1
    days_in_month = (31, 29 if isleap(year) else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[month - 1]
    return int(date.replace(year=year, month=month, day=min(date.day, days_in_month)).timestamp())


def anniversary(start):
    date = datetime.fromtimestamp(start, timezone.utc)
    day = 28 if (date.month, date.day) == (2, 29) and not isleap(date.year + 1) else date.day
    return int(date.replace(year=date.year + 1, day=day).timestamp())


def refund(start, end, now, renewal=False, paid=ANNUAL, credited=0):
    """Integer UTC seconds. Round unused time up to a cent, then deduct prior credits."""
    require(all(type(n) is int for n in (start, end, now, paid, credited)))
    require(start < end and start <= now and 0 <= credited <= paid)
    if now >= end:
        return 0
    duration = end - start
    unused = (paid * (end - now) + duration - 1) // duration
    full = now - start < (72 if renewal else 24) * 3600
    return max(0, (paid if full else unused) - credited)


def period(kind, now, interval="annual"):
    if kind == "trial":
        return dict(kind=kind, interval="trial", amount=0, start=now, end=now + TRIAL_DAYS * DAY,
                    renew=False, id=secrets.token_hex(16), cancelled=None, returned=0)
    require(interval in ("monthly", "annual"))
    amount = MONTHLY if interval == "monthly" else ANNUAL
    end = month_anniversary(now) if interval == "monthly" else anniversary(now)
    return dict(kind=kind, interval=interval, amount=amount, start=now, end=end,
                renew=True, id=secrets.token_hex(16), cancelled=None, returned=0)


def active(plan, now):
    return plan["cancelled"] is None and plan["start"] <= now < plan["end"]


def quote(plan, now):
    if not active(plan, now) or plan["kind"] == "trial":
        return 0
    return refund(plan["start"], plan["end"], now, plan["kind"] == "renewal", paid=plan.get("amount", ANNUAL))


def request(db, tenant, data, now, *, play_verifier=None):
    """Tenant comes from the server session. Serialize commands and journal events together."""
    with closing(sqlite3.connect(db, isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        result = transact(con, tenant, data, now, play_verifier=play_verifier)
        con.commit()
        return result


def apply_play_rtdn(db, notification, now, *, play_verifier=None):
    """Apply a parsed Google Play subscription RTDN notification."""
    token = notification.get("purchaseToken", "")
    if not isinstance(token, str) or not token.strip():
        return {"handled": False, "reason": "missing_token"}
    token_hash = digest(token.strip())
    with closing(sqlite3.connect(db, isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        con.execute("CREATE TABLE IF NOT EXISTS homes (tenant TEXT PRIMARY KEY, state TEXT)")
        con.execute("CREATE TABLE IF NOT EXISTS journal (tenant TEXT, period TEXT, event TEXT, cents INTEGER, "
                    "at INTEGER, PRIMARY KEY(tenant,period,event))")
        con.execute("CREATE TABLE IF NOT EXISTS play_tokens (token_hash TEXT PRIMARY KEY, tenant TEXT NOT NULL)")
        tok_row = con.execute("SELECT tenant FROM play_tokens WHERE token_hash=?", (token_hash,)).fetchone()
        if not tok_row:
            con.commit()
            return {"handled": False, "reason": "unknown_token"}
        tenant = tok_row[0]
        row = con.execute("SELECT state FROM homes WHERE tenant=?", (tenant,)).fetchone()
        if not row:
            con.commit()
            return {"handled": False, "reason": "unknown_tenant"}
        state = json.loads(row[0])
        plan = state.get("plan")
        if not plan:
            con.commit()
            return {"handled": False, "reason": "no_plan"}

        def record(event, cents=0):
            con.execute("INSERT OR IGNORE INTO journal VALUES(?,?,?,?,?)",
                        (tenant, plan["id"], event, cents, now))

        if play_verifier is not None:
            verified = play_verifier(token.strip())
            expiry = int(verified["expiryTime"])
            plan["playState"] = str(verified.get("subscriptionState") or "")
            if verified.get("expired"):
                plan["renew"] = False
                plan["cancelled"] = plan.get("cancelled") if plan.get("cancelled") is not None else now
                plan["end"] = min(plan["end"], expiry, now)
                record("play_expired")
            elif verified.get("cancelled"):
                plan["renew"] = False
                plan["end"] = expiry
                record("play_cancel_scheduled")
            elif verified.get("active"):
                plan["cancelled"] = None
                plan["renew"] = bool(verified.get("autoRenew", True))
                plan["end"] = max(plan["end"], expiry)
                record("play_renewed")
        else:
            notif_type = notification.get("notificationType")
            if notif_type == 3:
                plan["renew"] = False
                record("play_cancel_scheduled")
            elif notif_type in (5, 10, 12, 13):
                plan["renew"] = False
                plan["cancelled"] = now
                plan["end"] = min(plan["end"], now)
                record("play_expired")
            elif notif_type in (1, 2, 7):
                plan["cancelled"] = None
                plan["renew"] = True
                if plan["end"] <= now:
                    interval = plan.get("interval", "monthly")
                    plan["end"] = month_anniversary(now) if interval == "monthly" else anniversary(now)
                record("play_renewed")

        state["plan"] = plan
        con.execute("INSERT OR REPLACE INTO homes VALUES(?,?)", (tenant, json.dumps(state)))
        con.commit()
        return {"handled": True, "tenant": tenant, "active": active(plan, now)}


def empty_for_restore(state):
    home=state["home"]
    return not (home["children"] or home["devices"] or state.get("tickets") or home.get("cards")
                or home.get("family") or studio.book(home)!=studio.book({})
                or home.get("studio",studio.defaults())!=studio.defaults())


def transact(con, tenant, data, now, hosts=(), *, parents=(), removed=None, actor=None, play_verifier=None):
    action = {}
    con.execute("CREATE TABLE IF NOT EXISTS homes (tenant TEXT PRIMARY KEY, state TEXT)")
    con.execute("CREATE TABLE IF NOT EXISTS journal (tenant TEXT, period TEXT, event TEXT, cents INTEGER, "
                "at INTEGER, PRIMARY KEY(tenant,period,event))")
    con.execute("CREATE TABLE IF NOT EXISTS play_tokens (token_hash TEXT PRIMARY KEY, tenant TEXT NOT NULL)")
    row = con.execute("SELECT state FROM homes WHERE tenant=?", (tenant,)).fetchone()
    state = json.loads(row[0]) if row else dict(home=initial("owner"), plan=None)
    plan, home = state["plan"], state["home"]
    op = data["op"]

    if removed:
        from custom_components.kids_phone.policy import reconcile_time_requests
        import time
        home["permissions"].pop("hosted:"+removed, None)
        home["permissions"].pop("schedule:"+removed, None)
        home["permissions"].pop("hosted_req:"+removed, None)
        reconcile_time_requests(home, int(time.time()))
    if removed and "parent:"+removed in home.get("cards", {}):
        family.save(home, "parent:"+removed, None)

    def record(event, cents=0):
        con.execute("INSERT OR IGNORE INTO journal VALUES(?,?,?,?,?)",
                    (tenant, plan["id"], event, cents, now))

    if op == "trial":
        require(plan is None)
        plan = period("trial", now)
        record("trial")
    elif op == "export":
        from .portable import seal
        action = {"archive":seal(home,data["archivePhrase"])}
    elif op == "read":
        pass
    elif op == "locationHistory":
        hours = data.get("hours")
        if type(hours) is int and 1 <= hours <= 2160:
            start_at = now - hours * 3600
            end_at = now + 60
        else:
            start_at = data.get("startAt", now - 24 * 3600)
            end_at = data.get("endAt", now + 60)
            require(type(start_at) is int and type(end_at) is int and 0 <= start_at <= end_at)
        action = {
            "locationHistory": {
                "startAt": start_at,
                "endAt": end_at,
                "tracks": locations.query_history(con, tenant, home, start_at, end_at),
            }
        }
    elif op == "dismissSchoolAlert":
        require(actor in parents and plan and active(plan, now))
        if "period" in data:
            require(data["period"] == plan["id"])
        alert_id = data.get("id")
        require(isinstance(alert_id, str) and 4 <= len(alert_id) <= 64)
        dismissed = locations.dismiss_school_alert(con, tenant, alert_id, actor, now)
        require(dismissed is not None)
        phones.ingest_audit_events(home, dismissed["device"], dismissed["child"], [
            {
                "id": "sad-" + secrets.token_hex(8),
                "at": now,
                "event": "school_alert_dismissed",
                "detail": f"{dismissed['schoolLabel']} alert dismissed by {actor}",
            }
        ])
        action = {"dismissedAlert": dismissed}
    elif op == "setParentPin":
        import base64
        import hashlib
        require(actor in parents and plan and active(plan, now))
        if "period" in data:
            require(data["period"] == plan["id"])
        parent_pins = dict(home.get("parentPins") or {})
        if bool(data.get("clear", False)):
            parent_pins.pop(actor, None)
            home["parentPins"] = parent_pins
            phones.ingest_audit_events(home, "account", actor, [
                {"id": "pp-" + secrets.token_hex(8), "at": now, "event": "recovery_pin_updated", "detail": f"parent unlock PIN cleared by {actor}"}
            ])
        else:
            is_pw = bool(data.get("isPassword", False))
            val = data.get("value")
            require(isinstance(val, str))
            if is_pw:
                require(4 <= len(val) <= 64 and any(ch.isalpha() for ch in val) and all(ord(ch) >= 32 and not (0xD800 <= ord(ch) <= 0xDFFF) for ch in val))
            else:
                require(4 <= len(val) <= 16 and all("0" <= ch <= "9" for ch in val))
            salt_hex = secrets.token_hex(16)
            dk = hashlib.pbkdf2_hmac("sha256", val.encode("utf-8"), salt_hex.encode("utf-8"), 600_000, dklen=32)
            verifier_b64 = base64.b64encode(dk).decode("ascii")
            parent_pins[actor] = {
                "parent": actor,
                "salt": salt_hex,
                "verifier": verifier_b64,
                "isPassword": is_pw,
                "updatedAt": now,
            }
            home["parentPins"] = parent_pins
            phones.ingest_audit_events(home, "account", actor, [
                {"id": "pp-" + secrets.token_hex(8), "at": now, "event": "recovery_pin_updated", "detail": f"parent unlock PIN updated by {actor}"}
            ])
        home["revision"] += 1
    else:
        require(plan and data["period"] == plan["id"])
        if op == "subscribe":
            require(plan["kind"] == "trial")
            if data.get("interval") == "monthly" and data.get("accept") is True:
                interval = "monthly"
            elif data.get("acceptMonthly") is True:
                interval = "monthly"
            elif (data.get("interval") == "annual" and data.get("accept") is True) or data.get("acceptAnnual") is True:
                interval = "annual"
            else:
                raise ValueError("Subscription confirmation required")
            plan = period("purchase", now, interval=interval)
            record("charge", plan["amount"])
        elif op == "verifyPlaySubscription":
            token = data.get("purchaseToken")
            product_id = data.get("productId")
            base_plan_id = data.get("basePlanId")
            require(isinstance(token, str) and 16 <= len(token) <= 512 and token.strip() == token)
            require(product_id == "family_phone_household")
            require(base_plan_id in ("monthly", "annual"))
            verified = None
            if play_verifier is not None:
                verified = play_verifier(token)
                require(verified.get("productId") == product_id)
                require(verified.get("basePlanId") in ("monthly", "annual"))
                require(verified.get("active") is True)
                interval = verified["basePlanId"]
            else:
                interval = base_plan_id
            token_hash = digest(token)
            if plan.get("source") == "google_play" and plan.get("purchaseTokenHash") == token_hash and active(plan, now):
                if verified is not None:
                    plan["end"] = int(verified["expiryTime"])
                    plan["renew"] = bool(verified.get("autoRenew", True))
                    plan["playState"] = str(verified.get("subscriptionState") or "")
            else:
                plan = period("purchase", now, interval=interval)
                if verified is not None:
                    plan["end"] = int(verified["expiryTime"])
                    plan["renew"] = bool(verified.get("autoRenew", True))
                    plan["playState"] = str(verified.get("subscriptionState") or "")
                plan["source"] = "google_play"
                plan["productId"] = product_id
                plan["purchaseTokenHash"] = token_hash
                record("google_play_charge", plan["amount"])
            con.execute("INSERT OR REPLACE INTO play_tokens (token_hash, tenant) VALUES (?, ?)", (token_hash, tenant))
        elif op == "tick":
            # Only the test scheduler can call this. Never bill on reads or trial expiry.
            if plan["renew"] and plan["cancelled"] is None:
                left = plan["end"] - now
                interval = plan.get("interval", "annual")
                if left <= 0:
                    next_end = month_anniversary(plan["end"]) if interval == "monthly" else anniversary(plan["end"])
                    require(now < next_end)
                    plan = period("renewal", plan["end"], interval=interval)
                    record("charge", plan["amount"])
                elif left <= 2 * DAY:
                    record("48h reminder")
                elif interval != "monthly" and left <= 14 * DAY:
                    record("14d reminder")
        elif op == "cancel":
            if plan["cancelled"] is None:
                require(active(plan, now))
                amount = quote(plan, now)
                require(data["quote"] == amount)
                plan.update(cancelled=now, returned=amount, renew=False)
                record("cancel")
                if amount:
                    record("refund", amount)
        else:
            require(active(plan, now))
            if op == "stop_renewal":
                require(plan["kind"] != "trial")
                plan["renew"] = False
                record("renewal off")
            else:
                require(data["revision"] == home["revision"])
                engine = Household(home)
                if op == "import":
                    from .portable import open_settings
                    require(empty_for_restore(state))
                    home,_ = open_settings(data["archive"],data["archivePhrase"])
                    state["home"] = home
                elif op == "requestDecision":
                    require(actor in parents and type(data.get("approve")) is bool)
                    current = phones.pending_requests(home).get(data["request"])
                    require(current and current["state"] == "pending" and
                            all(data.get(k) == current[k] for k in ("device", "child", "kind", "until", "revision") if k in current))
                    issuer = "hosted_req:" + actor
                    rights = REVIEW_RIGHTS | (APK_RIGHTS if current["kind"] == "install" else frozenset())
                    home["permissions"][issuer] = sorted(rights)
                    decision_args = dict(id=data["request"], approve=data["approve"])
                    if "minutes" in current and data["approve"]:
                        minutes = data["minutes"]
                        require(type(minutes) is int and 1 <= minutes <= current["minutes"])
                        decision_args["minutes"] = minutes
                    action = engine.admin(issuer, "decision", decision_args)
                elif op == "scheduleDecision":
                    require(actor in parents and type(data["approve"]) is bool)
                    current=phones.schedule_requests(home).get(data["request"])
                    require(current and current["state"]=="pending" and
                            all(data[k]==current[k] for k in ("device","scope","child","until","revision")))
                    minutes=data["minutes"]
                    require(type(minutes) is int and 1<=minutes<=current["minutes"])
                    issuer="schedule:"+actor
                    home["permissions"][issuer]=sorted(REVIEW_RIGHTS)
                    action=engine.admin(issuer,"decision",dict(id=data["request"],approve=data["approve"],minutes=minutes))
                elif op == "withdrawAccess":
                    require(actor in parents)
                    issuer = "hosted:" + actor
                    home["permissions"][issuer] = ["unlock"]
                    action = engine.admin(issuer, "withdraw_unlock", dict(id=data["request"],
                        device=data["device"], child=data["child"], until=data["until"], minutes=data["minutes"]))
                elif op == "parentAccess":
                    require(actor in parents and type(data["approve"]) is bool)
                    current = phones.unlocks(home).get(data["request"])
                    require(current and all(data[key] == current[key] for key in ("device","until","child")))
                    minutes = data["minutes"]
                    require(type(minutes) is int and 1 <= minutes <= current["minutes"])
                    issuer = "hosted:" + actor
                    home["permissions"][issuer] = ["unlock"]
                    action = engine.admin(issuer, "decision", dict(id=data["request"],
                                           approve=data["approve"], minutes=minutes))
                elif op in ("pair","confirm","revoke"):
                    action = phones.manage(con,tenant,state,data,hosts)
                elif op in ("assign","policy","period","groups"):
                    studio.change(home,data)
                elif op == "network":
                    child=home["children"][data["child"]]
                    overrides={k:v for k,v in child["overrides"].items() if k not in ("dns","vpn")}
                    if data.get("inherit") is not True:
                        phones.validate_network(data["dns"],data["vpn"])
                        overrides.update(dns=data["dns"].lower(),vpn=data["vpn"])
                    engine.admin("owner","child",dict(name=data["child"],profile=child["profile"],overrides=overrides))
                elif op == "rules":
                    child = home["children"][data["child"]]
                    changes = data["changes"]
                    require(type(changes) is dict and changes and
                            set(changes) <= {"requests","breaks","apps","texting","weekdayStart","weekendStart","end",
                                             "onlineMinutes","offlineMinutes","playStoreMode"})
                    play_mode = changes.pop("playStoreMode", None) if "playStoreMode" in changes else None
                    if play_mode is not None:
                        require(play_mode in ("blocked", "quarantine"))
                        modes = dict(home.get("playStoreModes") or {})
                        modes[data["child"]] = play_mode
                        home["playStoreModes"] = modes
                    if not changes:
                        home["revision"] += 1
                    else:
                        require(type(changes.get("apps",{})) is dict)
                        overrides = {**child["overrides"],**changes}
                        if "requests" in changes:
                            validate_portable_overrides({"requests":changes["requests"]})
                            previous=child["overrides"].get("requests",{})
                            overrides["requests"]={**previous,"schedule":{**previous.get("schedule",{}),
                                                                         **changes["requests"]["schedule"]}}
                        for key in ("onlineMinutes","offlineMinutes"):
                            if key in changes:
                                if changes[key] is None:
                                    overrides.pop(key)
                                else:
                                    require(type(changes[key]) is int and 1<=changes[key]<=1440)
                        engine.admin("owner","child",dict(name=data["child"],profile=child["profile"],overrides=overrides))
                elif op == "quarantineDecision":
                    require(actor in parents)
                    from custom_components.kids_phone.policy import valid_app_package
                    child_name = data["child"]
                    dev_id = data["device"]
                    pkg = data["package"]
                    decision = data["decision"]
                    require(child_name in home["children"] and valid_app_package(pkg) and decision in ("approve", "uninstall"))
                    record = home["devices"].get(dev_id)
                    require(record and record.get("confirmed") and not record.get("rollbackDetected") and record["child"] == child_name)
                    qapps = dict(record.get("quarantinedApps") or {})
                    qapps.pop(pkg, None)
                    record["quarantinedApps"] = qapps
                    if decision == "approve":
                        child = home["children"][child_name]
                        apps = dict(child["overrides"].get("apps") or home["profiles"][child["profile"]]["apps"])
                        apps[pkg] = "allow"
                        overrides = {**child["overrides"], "apps": apps}
                        engine.admin("owner", "child", dict(name=child_name, profile=child["profile"], overrides=overrides))
                        weekly = dict(home.get("weeklyPolicies") or {})
                        pols = [dict(p, apps=list(p.get("apps") or [])) for p in (weekly.get(child_name) or default_weekly_policies(apps))]
                        for pol in pols:
                            if pol.get("isDefault") and pkg not in pol["apps"] and len(pol["apps"]) < 80:
                                pol["apps"].append(pkg)
                        weekly[child_name] = pols
                        home["weeklyPolicies"] = weekly
                        phones.ingest_audit_events(home, dev_id, child_name, [
                            {"id": "qa-" + secrets.token_hex(8), "at": now, "event": "quarantine_approved", "detail": f"{pkg} approved by {actor}"}
                        ])
                    else:
                        uninstalls = list(record.get("pendingUninstalls") or [])
                        if pkg not in uninstalls:
                            uninstalls.append(pkg)
                        record["pendingUninstalls"] = uninstalls
                        home["revision"] += 1
                        phones.ingest_audit_events(home, dev_id, child_name, [
                            {"id": "qu-" + secrets.token_hex(8), "at": now, "event": "quarantine_uninstall", "detail": f"{pkg} uninstall requested by {actor}"}
                        ])
                elif op == "country":
                    engine.admin("owner","directory",dict(action="country",country=data["country"],
                                                          expectedRevision=home["revision"]))
                elif op == "preferences":
                    prefs = dict(home.get("preferences") or {})
                    if "timezone" in data:
                        tz = data["timezone"]
                        require(type(tz) is str and len(tz) <= 64 and (tz == "" or re.fullmatch(r"[A-Za-z0-9_+-]+(?:/[A-Za-z0-9_+-]+){0,2}", tz)))
                        prefs["timezone"] = tz
                    if "timeFormat" in data:
                        fmt = data["timeFormat"]
                        require(fmt in ("12h", "24h"))
                        prefs["timeFormat"] = fmt
                    home["preferences"] = prefs
                    if data.get("country"):
                        engine.admin("owner","directory",dict(action="country",country=data["country"],
                                                              expectedRevision=home["revision"]))
                elif op == "addGroup":
                    engine.admin("owner","directory",dict(action="group",name=data["name"],expectedRevision=home["revision"]))
                elif op == "review":
                    item = home["suggestions"][data["request"]]
                    choice = data["choice"]
                    require(choice in ("decline","family","child"))
                    engine.admin("owner","directory",dict(**item, request=data["request"],
                        action="decline" if choice=="decline" else "save",family=choice=="family",groups=data.get("groups",[]),
                        expectedRevision=home["revision"]))
                elif op == "deviceCommand":
                    require(actor in parents)
                    import base64
                    import hashlib
                    child_name = data.get("child")
                    dev_id = data.get("device")
                    cmd_kind = data.get("command")
                    require(child_name in home["children"] and isinstance(dev_id, str))
                    record = home["devices"].get(dev_id)
                    require(record and record.get("confirmed") and not record.get("rollbackDetected") and record["child"] == child_name)
                    require(cmd_kind in ("lock_kids_mode", "unlock_parent_mode", "set_recovery_pin", "release_kiosk", "remove_device_owner", "locate_now"))
                    cmds = [
                        c for c in (record.get("pendingCommands") or [])
                        if not (c.get("expiresAt") and c["expiresAt"] <= now)
                    ]
                    if cmd_kind == "lock_kids_mode":
                        cmds = [c for c in cmds if c.get("kind") not in ("lock_kids_mode", "unlock_parent_mode", "release_kiosk")]
                        home["requests"] = {
                            k: v for k, v in home.get("requests", {}).items()
                            if not (v.get("device") == dev_id and v.get("kind") == "unlock")
                        }
                        cmds.append({"id": "cmd-" + secrets.token_hex(8), "kind": "lock_kids_mode", "at": now})
                    elif cmd_kind == "unlock_parent_mode":
                        mins = data.get("minutes", 15)
                        require(type(mins) is int and 1 <= mins <= 120)
                        cmds = [c for c in cmds if c.get("kind") not in ("lock_kids_mode", "unlock_parent_mode")]
                        cmds.append({
                            "id": "cmd-" + secrets.token_hex(8),
                            "kind": "unlock_parent_mode",
                            "minutes": mins,
                            "expiresAt": now + mins * 60,
                            "at": now,
                        })
                        phones.ingest_audit_events(home, dev_id, child_name, [
                            {"id": "ru-" + secrets.token_hex(8), "at": now, "event": "online_unlock_approved", "detail": f"{mins}m approved by {actor}"}
                        ])
                    elif cmd_kind == "set_recovery_pin":
                        is_pw = bool(data.get("isPassword", False))
                        val = data.get("value")
                        require(isinstance(val, str))
                        if is_pw:
                            require(4 <= len(val) <= 64 and any(ch.isalpha() for ch in val) and all(ord(ch) >= 32 and not (0xD800 <= ord(ch) <= 0xDFFF) for ch in val))
                        else:
                            require(4 <= len(val) <= 16 and all("0" <= ch <= "9" for ch in val))
                        salt_hex = secrets.token_hex(16)
                        dk = hashlib.pbkdf2_hmac("sha256", val.encode("utf-8"), salt_hex.encode("utf-8"), 600_000, dklen=32)
                        verifier_b64 = base64.b64encode(dk).decode("ascii")
                        cmds = [c for c in cmds if c.get("kind") != "set_recovery_pin"]
                        cmds.append({
                            "id": "cmd-" + secrets.token_hex(8),
                            "kind": "set_recovery_pin",
                            "salt": salt_hex,
                            "verifier": verifier_b64,
                            "isPassword": is_pw,
                            "at": now,
                        })
                        record["pinKind"] = "password" if is_pw else "pin"
                        phones.ingest_audit_events(home, dev_id, child_name, [
                            {"id": "rp-" + secrets.token_hex(8), "at": now, "event": "recovery_pin_updated", "detail": f"updated by {actor}"}
                        ])
                    elif cmd_kind == "release_kiosk":
                        cmds = [c for c in cmds if c.get("kind") not in ("lock_kids_mode", "release_kiosk")]
                        cmds.append({"id": "cmd-" + secrets.token_hex(8), "kind": "release_kiosk", "at": now})
                    elif cmd_kind == "remove_device_owner":
                        cmds = [c for c in cmds if c.get("kind") != "remove_device_owner"]
                        cmds.append({"id": "cmd-" + secrets.token_hex(8), "kind": "remove_device_owner", "at": now})
                    elif cmd_kind == "locate_now":
                        cmds = [c for c in cmds if c.get("kind") != "locate_now"]
                        cmds.append({"id": "cmd-" + secrets.token_hex(8), "kind": "locate_now", "at": now, "expiresAt": now + 900})
                    record["pendingCommands"] = cmds[-12:]
                    home["revision"] += 1
                elif op == "locateNow":
                    require(actor in parents)
                    target_child = data.get("child")
                    if target_child is not None:
                        require(target_child in home["children"])
                    queued = 0
                    for dev_id, record in home["devices"].items():
                        if not record.get("confirmed") or record.get("rollbackDetected"):
                            continue
                        if target_child is not None and record.get("child") != target_child:
                            continue
                        cmds = [
                            c for c in (record.get("pendingCommands") or [])
                            if not (c.get("expiresAt") and c["expiresAt"] <= now) and c.get("kind") != "locate_now"
                        ]
                        cmds.append({"id": "cmd-" + secrets.token_hex(8), "kind": "locate_now", "at": now, "expiresAt": now + 900})
                        record["pendingCommands"] = cmds[-12:]
                        queued += 1
                    if queued > 0:
                        home["revision"] += 1
                    action = {"locatedDevices": queued}
                elif op == "saveWeeklyPolicies":
                    import copy as _copy
                    child_name = data.get("child")
                    require(child_name in home["children"])
                    cleaned = validate_weekly_policies(data.get("policies"))
                    weekly = dict(home.get("weeklyPolicies") or {})
                    weekly[child_name] = cleaned

                    def _sync_default_apps(c_name, pol_list):
                        def_pol = next(p for p in pol_list if p["isDefault"])
                        c_rec = home["children"][c_name]
                        ovr = dict(c_rec.get("overrides") or {})
                        ex_apps = dict(ovr.get("apps") or home["profiles"][c_rec["profile"]].get("apps", {}))
                        def_set = set(def_pol["apps"])
                        n_apps = {pkg: "allow" for pkg in def_set}
                        for pkg, mode in ex_apps.items():
                            if pkg not in n_apps and mode in ("ask", "install"):
                                n_apps[pkg] = mode
                        ovr["apps"] = n_apps
                        c_rec["overrides"] = ovr

                    _sync_default_apps(child_name, cleaned)

                    also_apply = data.get("alsoApplyTo")
                    if isinstance(also_apply, list) and also_apply:
                        edited_id = data.get("editedPolicyId")
                        deleted_name = str(data.get("deletedPolicyName") or "").strip().casefold()
                        edited_pol = (
                            next((p for p in cleaned if p["id"] == edited_id), None)
                            if isinstance(edited_id, str) and edited_id
                            else None
                        )
                        for sib in also_apply[:20]:
                            require(isinstance(sib, str) and sib in home["children"])
                            if sib == child_name:
                                continue
                            if edited_pol is not None:
                                sib_cur = _copy.deepcopy(
                                    weekly.get(sib)
                                    or default_weekly_policies(
                                        home["children"][sib].get("overrides", {}).get(
                                            "apps",
                                            home["profiles"][home["children"][sib]["profile"]]["apps"],
                                        )
                                    )
                                )
                                matched_idx = next(
                                    (
                                        idx for idx, sp in enumerate(sib_cur)
                                        if (edited_pol["isDefault"] and sp.get("isDefault"))
                                        or (not edited_pol["isDefault"] and not sp.get("isDefault") and (
                                            sp.get("id") == edited_pol["id"]
                                            or sp.get("name", "").casefold() == edited_pol["name"].casefold()
                                        ))
                                    ),
                                    None,
                                )
                                cloned = _copy.deepcopy(edited_pol)
                                cloned["apps"] = _adapt_apps_for_child(home, sib, cloned["apps"])
                                if matched_idx is not None:
                                    cloned["id"] = sib_cur[matched_idx]["id"]
                                    cloned["isDefault"] = bool(sib_cur[matched_idx].get("isDefault"))
                                    if cloned["isDefault"]:
                                        cloned["windows"] = []
                                    sib_cur[matched_idx] = cloned
                                elif not cloned["isDefault"] and len(sib_cur) < 12:
                                    sib_cur.append(cloned)
                                weekly[sib] = validate_weekly_policies(sib_cur)
                            elif deleted_name:
                                sib_cur = _copy.deepcopy(weekly.get(sib) or [])
                                if sib_cur:
                                    filtered = [
                                        sp for sp in sib_cur
                                        if sp.get("isDefault") or sp.get("name", "").casefold() != deleted_name
                                    ]
                                    if len(filtered) != len(sib_cur):
                                        weekly[sib] = validate_weekly_policies(filtered)
                            else:
                                sib_pols = _copy.deepcopy(cleaned)
                                for sp in sib_pols:
                                    sp["apps"] = _adapt_apps_for_child(home, sib, sp["apps"])
                                weekly[sib] = sib_pols
                            if sib in weekly:
                                _sync_default_apps(sib, weekly[sib])

                    home["weeklyPolicies"] = weekly
                    home["revision"] += 1
                elif op == "setSchoolZone":
                    require(actor in parents)
                    child_name = data.get("child")
                    require(child_name in home["children"])
                    enabled = data.get("enabled")
                    require(type(enabled) is bool)
                    raw_label = data.get("label", "")
                    require(isinstance(raw_label, str))
                    zone_label = raw_label.strip()
                    require(len(zone_label) <= 64)
                    radius_m = data.get("radiusMeters", 250)
                    grace_m = data.get("graceMinutes", 10)
                    require(type(radius_m) is int and 100 <= radius_m <= 2000)
                    require(type(grace_m) is int and 0 <= grace_m <= 60)
                    zones = dict(home.get("schoolZones") or {})
                    prev_zone = zones.get(child_name) if isinstance(zones.get(child_name), dict) else None
                    lat = data.get("lat")
                    lon = data.get("lon")
                    if lat is None and lon is None and not enabled and prev_zone:
                        lat = prev_zone.get("lat")
                        lon = prev_zone.get("lon")
                    if enabled or (lat is not None or lon is not None):
                        require(locations._valid_coord(lat, lon))
                        z_lat = round(float(lat), 6)
                        z_lon = round(float(lon), 6)
                    else:
                        z_lat = 0.0
                        z_lon = 0.0
                    zones[child_name] = {
                        "enabled": enabled,
                        "label": zone_label or (prev_zone.get("label") if prev_zone else "") or "School",
                        "lat": z_lat,
                        "lon": z_lon,
                        "radiusMeters": radius_m,
                        "graceMinutes": grace_m,
                    }
                    home["schoolZones"] = zones
                    home["revision"] += 1
                    if not enabled:
                        locations.resolve_active_alerts_for_child(con, tenant, child_name, now)
                elif op == "copyChildSettings":
                    import copy as _copy
                    src = data.get("sourceChild")
                    targets = data.get("targetChildren")
                    require(src in home["children"] and isinstance(targets, list) and 1 <= len(targets) <= 20)
                    inc_policies = bool(data.get("includePolicies", True))
                    inc_apps = bool(data.get("includeApps", inc_policies))
                    has_safety_alias = "includeSafety" in data
                    inc_safety = bool(data.get("includeSafety", True))
                    inc_network = inc_safety if has_safety_alias else bool(data.get("includeNetwork", True))
                    inc_play = inc_safety if has_safety_alias else bool(data.get("includePlayStore", True))
                    require(inc_policies or inc_apps or inc_network or inc_play)
                    src_rec = home["children"][src]
                    src_prof = home["profiles"][src_rec["profile"]]
                    src_ovr = dict(src_rec.get("overrides") or {})
                    src_apps = dict(src_ovr.get("apps") or src_prof.get("apps", {}))
                    weekly = dict(home.get("weeklyPolicies") or {})
                    src_weekly = weekly.get(src) or default_weekly_policies(src_apps)
                    src_def_apps = list(next(p for p in src_weekly if p["isDefault"])["apps"])
                    ps_modes = dict(home.get("playStoreModes") or {})
                    src_ps = ps_modes.get(src, "quarantine")
                    for tgt in targets:
                        require(isinstance(tgt, str) and tgt in home["children"] and tgt != src)
                        tgt_rec = home["children"][tgt]
                        tgt_ovr = dict(tgt_rec.get("overrides") or {})
                        if inc_policies:
                            cloned_pols = _copy.deepcopy(src_weekly)
                            if not inc_apps:
                                tgt_cur = weekly.get(tgt) or default_weekly_policies(
                                    tgt_ovr.get("apps") or home["profiles"][tgt_rec["profile"]].get("apps", {})
                                )
                                tgt_def_apps = list(next(p for p in tgt_cur if p["isDefault"])["apps"])
                                for cp in cloned_pols:
                                    if cp["isDefault"]:
                                        cp["apps"] = tgt_def_apps
                            else:
                                for cp in cloned_pols:
                                    cp["apps"] = _adapt_apps_for_child(home, tgt, cp["apps"])
                            weekly[tgt] = cloned_pols
                            def_pol = next(p for p in weekly[tgt] if p["isDefault"])
                            tgt_ovr["apps"] = {pkg: "allow" for pkg in def_pol["apps"]}
                        elif inc_apps:
                            adapted_def = _adapt_apps_for_child(home, tgt, src_def_apps)
                            tgt_cur = _copy.deepcopy(
                                weekly.get(tgt) or default_weekly_policies(
                                    tgt_ovr.get("apps") or home["profiles"][tgt_rec["profile"]].get("apps", {})
                                )
                            )
                            for cp in tgt_cur:
                                if cp["isDefault"]:
                                    cp["apps"] = list(adapted_def)
                            weekly[tgt] = tgt_cur
                            tgt_ovr["apps"] = {pkg: "allow" for pkg in adapted_def}
                        if inc_network:
                            for nf in ("dns", "vpn"):
                                if nf in src_ovr:
                                    tgt_ovr[nf] = src_ovr[nf]
                                elif src_prof.get(nf):
                                    tgt_ovr[nf] = src_prof[nf]
                                else:
                                    tgt_ovr.pop(nf, None)
                        if inc_play:
                            ps_modes[tgt] = src_ps
                        tgt_rec["overrides"] = tgt_ovr
                    home["weeklyPolicies"] = weekly
                    home["playStoreModes"] = ps_modes
                    home["revision"] += 1
                elif op in ("child","editChild","deleteChild"):
                    import copy as _copy
                    family.child(con, tenant, state, data)
                    copy_from = data.get("copyFrom")
                    if op == "child" and isinstance(copy_from, str) and copy_from in home["children"]:
                        created_name = next(
                            (k for k in home["children"] if k.casefold() == str(data.get("name", "")).strip().casefold()),
                            None,
                        )
                        if created_name and created_name != copy_from:
                            src_rec = home["children"][copy_from]
                            src_prof = home["profiles"][src_rec["profile"]]
                            src_ovr = dict(src_rec.get("overrides") or {})
                            src_apps = dict(src_ovr.get("apps") or src_prof.get("apps", {}))
                            weekly = dict(home.get("weeklyPolicies") or {})
                            weekly[created_name] = _copy.deepcopy(weekly.get(copy_from) or default_weekly_policies(src_apps))
                            home["weeklyPolicies"] = weekly
                            ps_modes = dict(home.get("playStoreModes") or {})
                            ps_modes[created_name] = ps_modes.get(copy_from, "quarantine")
                            home["playStoreModes"] = ps_modes
                            home["children"][created_name]["overrides"] = _copy.deepcopy(src_ovr)
                            home["revision"] += 1
                elif op in ("editSaved","removeSaved"):
                    key = "saved:"+data["saved"]
                    require(key in home.get("cards",{}))
                    family.save(home, key, data if op=="editSaved" else None)
                elif op == "parentContact":
                    require(data["parent"] in parents)
                    family.save(home, "parent:"+data["parent"], data)
                elif op in ("editContact", "removeContact"):
                    family.change_contact(home, data)
                elif op == "contact":
                    require(type(data["family"]) is bool)
                    engine.admin("owner", "directory", dict(action="save", child=data["child"],
                        family=data["family"], name=data["name"], number=data["number"],
                        address=data.get("address",""), expectedRevision=home["revision"]))
                else:
                    raise ValueError("Unknown command")
                if op in {"child","editChild","parentContact","editSaved","contact","editContact"} and "suggestedCountry" in data:
                    require(data.get("number") and not studio.book(home).get("country"))
                    engine.admin("owner","directory",dict(action="country",country=data["suggestedCountry"],
                                                          expectedRevision=home["revision"]))
    state["plan"] = plan
    if removed or op not in ("read","export","locationHistory"):
        con.execute("INSERT OR REPLACE INTO homes VALUES(?,?)", (tenant, json.dumps(state)))
    events = con.execute("SELECT event,cents,at FROM journal WHERE tenant=? ORDER BY rowid", (tenant,)).fetchall()
    rules = {child:{field:values.get("overrides",{}).get(field,home["profiles"][values["profile"]][field])
                    for field in ("apps","texting","weekdayStart","weekendStart","end","dns","vpn")}
             for child,values in home["children"].items()}
    for child, values in home["children"].items():
        profile = home["profiles"][values["profile"]]
        rules[child]["breaks"] = values["overrides"].get("breaks", profile.get("breaks", []))
        rules[child]["playStoreMode"] = (home.get("playStoreModes") or {}).get(child, "quarantine")
        schedule={**profile["requests"]["schedule"],**values["overrides"].get("requests",{}).get("schedule",{})}
        rules[child]["scheduleRequest"]={k:schedule[k] for k in ("enabled","minutes","expires","cooldown")}
        rules[child]["parentDefaults"] = {key:profile[key] for key in ("onlineMinutes","offlineMinutes")}
    can_restore = empty_for_restore(state)
    pending = phones.unlocks(home) if actor in parents and plan and active(plan,now) else {}
    approvals = phones.unlocks(home, approved=True) if actor in parents and plan and active(plan,now) else {}
    exceptions=phones.schedule_requests(home) if actor in parents and plan and active(plan,now) else {}
    pending_reqs=phones.pending_requests(home) if actor in parents and plan and active(plan,now) else {}
    installed_apps = {}
    for record in home["devices"].values():
        if record.get("confirmed") and not record.get("rollbackDetected") and record.get("installedApps"):
            installed_apps.setdefault(record["child"], {}).update(record["installedApps"])
    audit_log = list(home.get("auditLog") or [])[-50:] if actor in parents else []
    weekly_policies = {
        child: (home.get("weeklyPolicies") or {}).get(child) or default_weekly_policies(rules[child]["apps"])
        for child in home["children"]
    }
    latest_locations = locations.latest_by_child(con, tenant, home)
    school_zones = {
        c: dict(z) for c, z in (home.get("schoolZones") or {}).items()
        if c in home["children"] and isinstance(z, dict)
    }
    school_alerts = (
        locations.recent_school_alerts(con, tenant, home, now)
        if actor in parents and plan and active(plan, now)
        else []
    )
    icon_digests = {}
    if actor in parents:
        relevant_pkgs = set(_STARTER_EVERYDAY_APPS) | set(studio.CATALOG) | {"com.android.chrome", "com.sec.android.app.sbrowser", "com.google.android.gm"}
        for grp in _OEM_ALIAS_GROUPS:
            relevant_pkgs.update(grp)
        for apps_map in installed_apps.values():
            relevant_pkgs.update(apps_map.keys())
        for pol_list in weekly_policies.values():
            for pol in pol_list:
                relevant_pkgs.update(pol.get("apps") or ())
        for r_val in rules.values():
            relevant_pkgs.update((r_val.get("apps") or {}).keys())
        for req_item in pending_reqs.values():
            if req_item.get("package"):
                relevant_pkgs.add(req_item["package"])
        icon_digests = app_icons.digests_for_packages(con, relevant_pkgs)
    icon_packages = sorted(icon_digests)
    parent_pins_raw = home.get("parentPins") or {}
    parent_pin_status = {
        pname: {
            "hasPin": True,
            "pinKind": "password" if entry.get("isPassword") else "pin",
            "updatedAt": int(entry.get("updatedAt") or 0),
        }
        for pname, entry in parent_pins_raw.items()
        if pname in parents and isinstance(entry, dict) and entry.get("verifier")
    }
    return dict(scheduleRequests=exceptions,pendingRequests=pending_reqs,unlocks=pending,unlockApprovals=approvals,studio=home.get("studio") or studio.defaults(), catalog=studio.CATALOG,
                installedApps=installed_apps, iconPackages=icon_packages, iconDigests=icon_digests, auditLog=audit_log, weeklyPolicies=weekly_policies, latestLocations=latest_locations,
                schoolZones=school_zones, schoolAlerts=school_alerts, parentPinStatus=parent_pin_status,
                controls=studio.CONTROLS,groups=studio.book(home)["groups"],canRestore=can_restore, familyCards=family.roster(home, parents), rules=rules, action=action, phones=phones.summary(home,now), enrollment=bool(hosts),
                suggestions=home.get("suggestions",{}), plan=plan, available=bool(plan and active(plan, now)), quote=quote(plan, now) if plan else 0,
                price=ANNUAL, annualPrice=ANNUAL, monthlyPrice=MONTHLY, trialDays=TRIAL_DAYS, profiles=PRESETS, events=events, revision=home["revision"],
                contactCountry=studio.book(home).get("country"),
                timezone=(home.get("preferences") or {}).get("timezone",""),
                timeFormat=(home.get("preferences") or {}).get("timeFormat","12h"),
                children=home["children"], contacts=home.get("directory", {}).get("entries", []))
