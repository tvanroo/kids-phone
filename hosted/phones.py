"""Android transport adapter. Only the isolated TLS harness enables enrollment."""
from contextlib import closing
import json
import secrets
import re
import sqlite3
import time

from custom_components.kids_phone.policy import Household, digest, require
from custom_components.kids_phone.studio import recent_report
from . import app_icons, locations


def routes(con):
    con.execute("CREATE TABLE IF NOT EXISTS routes (kind TEXT, id TEXT, tenant TEXT, PRIMARY KEY(kind,id))")


def update_routes(con, tenant, state):
    routes(con)
    con.execute("DELETE FROM routes WHERE tenant=?", (tenant,))
    for kind, items in (("ticket", state.get("tickets",{})), ("device",state["home"]["devices"])):
        con.executemany("INSERT INTO routes VALUES(?,?,?)", ((kind,k,tenant) for k in items))


def manage(con, tenant, state, data, hosts):
    import segno
    engine = Household(state["home"])
    engine.tickets = state.get("tickets",{})
    op = data["op"]
    if op == "pair":
        require(hosts)
        raw = engine.admin("owner",op,dict(child=data["child"],hosts=hosts))
        expires_at = int(engine.tickets[digest(raw["ticket"])][1])
        payload = json.dumps(raw,separators=(",",":"))
        result = {"child":data["child"],"qr":segno.make(payload).png_data_uri(scale=5),"payload":payload,"expiresAt":expires_at}
    elif op == "confirm":
        code = re.sub(r"[\s-]+", "", str(data["confirmation"]))
        result = engine.admin("owner",op,dict(device=data["device"],confirmation=code))
    else:
        require(op == "revoke")
        result = engine.admin("owner",op,dict(device=data["device"]))
    state["tickets"] = engine.tickets
    update_routes(con, tenant, state)
    return result


ALLOWED_AUDIT_EVENTS = frozenset((
    "offline_unlock_success",
    "offline_unlock_failed",
    "online_unlock_approved",
    "recovery_pin_updated",
    "kiosk_released",
    "kiosk_interrupted",
    "device_owner_removed",
    "network_restored",
    "subscription_released",
    "parent_mode_ended",
    "app_quarantined",
    "quarantine_approved",
    "quarantine_uninstall",
    "school_alert_dismissed",
    "screen_time_authorized",
    "screen_time_revoked",
))


def clean_quarantined_apps(raw):
    from custom_components.kids_phone.policy import valid_app_package
    if not isinstance(raw, dict):
        return {}
    out = {}
    for pkg, label in list(raw.items())[:20]:
        if isinstance(pkg, str) and valid_app_package(pkg):
            text = str(label or pkg).strip()[:64] or pkg
            out[pkg] = text
    return out


def clean_device_model(raw):
    if not isinstance(raw, str):
        return ""
    cleaned = re.sub(r"[\x00-\x1f\x7f]+", " ", raw)
    cleaned = re.sub(r"\s+", " ", cleaned).strip()
    return cleaned[:48]


def ingest_audit_events(home, device, child, raw_events):
    acked = []
    if not isinstance(raw_events, list):
        return acked
    log = list(home.get("auditLog") or [])
    seen = {e.get("id") for e in log if isinstance(e, dict)}
    for item in raw_events[:20]:
        if not isinstance(item, dict):
            continue
        eid = item.get("id")
        event = item.get("event")
        at = item.get("at")
        if not isinstance(eid, str) or not (4 <= len(eid) <= 64):
            continue
        if event not in ALLOWED_AUDIT_EVENTS or type(at) is not int or at <= 0:
            continue
        acked.append(eid)
        if eid in seen:
            continue
        entry = {
            "id": eid,
            "at": at,
            "event": event,
            "device": device,
            "child": child,
            "detail": str(item.get("detail") or "")[:160],
        }
        lat, lon = item.get("lat"), item.get("lon")
        if isinstance(lat, (int, float)) and not isinstance(lat, bool) and -90 <= lat <= 90:
            if isinstance(lon, (int, float)) and not isinstance(lon, bool) and -180 <= lon <= 180:
                entry["lat"] = round(float(lat), 3)
                entry["lon"] = round(float(lon), 3)
        log.append(entry)
        seen.add(eid)
    home["auditLog"] = log[-200:]
    return acked


def sync(db, device, proof, body, now):
    from .service import active
    require(type(body) is dict and type(device) is str and type(proof) is str)
    lookup = ("ticket",digest(body["ticket"])) if "ticket" in body else ("device",device)
    with closing(sqlite3.connect(db,isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        routes(con)
        row = con.execute("SELECT tenant,state FROM routes JOIN homes USING(tenant) WHERE kind=? AND id=?",
                          lookup).fetchone()
        require(row)
        tenant, state = row[0], json.loads(row[1])
        if not active(state["plan"], now):
            if lookup[0] == "device" and "contactWait" not in body:
                record = state["home"]["devices"].get(device)
                require(record and record.get("confirmed") and not record.get("rollbackDetected")
                        and secrets.compare_digest(digest(proof), record["keyHash"]))
                return {
                    "subscriptionEnded": True,
                    "releaseKiosk": True,
                    "reason": "cancelled" if state["plan"].get("cancelled") is not None else "expired",
                }
            raise ValueError("Subscription is not active")
        engine = Household(state["home"])
        engine.tickets = state.get("tickets",{})
        def stamp():
            record = state["home"]["devices"][device]
            child = record["child"]
            pending = sorted(k for k,v in state["home"].get("suggestions",{}).items() if v["child"]==child)
            # Wake the requesting phone's existing contact listener on a decision.
            schedule=[(rid,r["state"]) for rid,r in state["home"]["requests"].items()
                      if r["device"]==device and r["kind"]=="schedule"]
            return digest(json.dumps([record["keyHash"],child,state["home"]["revision"],pending,schedule]))

        if "contactWait" in body:
            record = state["home"]["devices"][device]
            require(set(body)=={"contactWait"} and type(body["contactWait"]) is str
                    and len(body["contactWait"])==64 and record["confirmed"]
                    and not record.get("rollbackDetected")
                    and secrets.compare_digest(digest(proof),record["keyHash"]))
            return {"changed":body["contactWait"] != stamp()}
        reply = engine.phone(device, proof, body, parent_group=False, report_at=now)
        if device in state["home"]["devices"]:
            dev_rec = state["home"]["devices"][device]
            if body.get("platform") in ("ios", "android"):
                dev_rec["platform"] = body["platform"]
            if body.get("screenTimeAuth") in ("approved", "denied", "notDetermined", "unsupported"):
                dev_rec["screenTimeAuth"] = body["screenTimeAuth"]
            if body.get("screenTimeMode") in ("child", "individual", "none"):
                dev_rec["screenTimeMode"] = body["screenTimeMode"]
        if "deviceModel" in body and device in state["home"]["devices"]:
            model = clean_device_model(body.get("deviceModel"))
            if model:
                state["home"]["devices"][device]["model"] = model
        if "hasPin" in body and device in state["home"]["devices"]:
            hp = body.get("hasPin")
            if isinstance(hp, bool):
                state["home"]["devices"][device]["hasPin"] = hp
        if "pinKind" in body and device in state["home"]["devices"]:
            pk = body.get("pinKind")
            if pk in ("pin", "password"):
                state["home"]["devices"][device]["pinKind"] = pk
        if "activePolicyName" in body and device in state["home"]["devices"]:
            ap = clean_device_model(body.get("activePolicyName"))
            if ap:
                state["home"]["devices"][device]["activePolicy"] = ap
        if "policy" in reply:
            record = state["home"]["devices"][device]
            raw_status = body.get("status")
            if isinstance(raw_status, dict) and raw_status.get("locationAccess") in ("background", "foreground", "denied"):
                record.setdefault("status", {})["locationAccess"] = raw_status["locationAccess"]
            child = record["child"]
            reply["childName"] = child
            if "locationPoints" in body:
                acked_loc_at = locations.ingest_points(con, tenant, child, device, body.get("locationPoints"), now)
                if acked_loc_at > 0:
                    reply["ackedLocationAt"] = acked_loc_at
                locations.evaluate_school_alert(con, tenant, state["home"], child, device, body.get("locationPoints"), now)
            owner_row = con.execute(
                "SELECT name, email FROM parents WHERE tenant=? AND role='owner' LIMIT 1",
                (tenant,),
            ).fetchone()
            if owner_row:
                oname, oemail = owner_row[0], owner_row[1] or ""
                reply["planOwner"] = f"{oname} ({oemail})" if oemail and oemail != oname else oname
            if state.get("plan"):
                reply["planKind"] = state["plan"].get("kind", "trial")
            mode = (state["home"].get("playStoreModes") or {}).get(child, "quarantine")
            reply["playStoreMode"] = mode if mode in ("blocked", "quarantine") else "quarantine"
            time_fmt = (state["home"].get("preferences") or {}).get("timeFormat", "12h")
            reply["timeFormat"] = time_fmt if time_fmt in ("12h", "24h") else "12h"
            active_parents = {
                r[0]
                for r in con.execute(
                    "SELECT name FROM parents WHERE tenant=? AND role IN ('owner','parent')",
                    (tenant,),
                ).fetchall()
            }
            parent_pins_raw = state["home"].get("parentPins") or {}
            reply["parentPins"] = [
                {
                    "parent": pname,
                    "salt": entry["salt"],
                    "verifier": entry["verifier"],
                    "isPassword": bool(entry.get("isPassword", False)),
                    "updatedAt": int(entry.get("updatedAt") or 0),
                }
                for pname, entry in sorted(parent_pins_raw.items())
                if pname in active_parents
                and isinstance(entry, dict)
                and isinstance(entry.get("salt"), str)
                and entry["salt"]
                and isinstance(entry.get("verifier"), str)
                and entry["verifier"]
            ]
            from .service import default_weekly_policies
            child_rec = state["home"]["children"].get(child)
            eff_apps = {}
            if child_rec:
                prof = state["home"]["profiles"][child_rec["profile"]]
                eff_apps = child_rec.get("overrides", {}).get("apps", prof.get("apps", {}))
            reply["weeklyPolicies"] = (state["home"].get("weeklyPolicies") or {}).get(child) or default_weekly_policies(eff_apps)
            if "quarantinedApps" in body:
                record["quarantinedApps"] = clean_quarantined_apps(body["quarantinedApps"])
            if "auditEvents" in body:
                acked = ingest_audit_events(state["home"], device, child, body["auditEvents"])
                if acked:
                    reply["ackedAuditIds"] = acked
            acked_cmds = body.get("ackedDeviceCommands")
            if isinstance(acked_cmds, list) and acked_cmds:
                ack_set = {str(x) for x in acked_cmds[:30] if isinstance(x, str) and len(x) <= 64}
                if ack_set:
                    existing_cmds = list(record.get("pendingCommands") or [])
                    record["pendingCommands"] = [c for c in existing_cmds if c.get("id") not in ack_set]
                    reply["clearedDeviceCommands"] = sorted(ack_set)
            active_cmds = [
                c for c in (record.get("pendingCommands") or [])
                if not (c.get("expiresAt") and c["expiresAt"] <= now)
            ]
            if active_cmds != (record.get("pendingCommands") or []):
                record["pendingCommands"] = active_cmds
            if active_cmds:
                reply["deviceCommands"] = active_cmds
            pending_uninstalls = record.pop("pendingUninstalls", None)
            if pending_uninstalls:
                reply["uninstallPackages"] = list(pending_uninstalls)
            if "appIcons" in body:
                app_icons.ingest_icons(con, body.get("appIcons"), now, body.get("installedAppVersions"))
            icon_candidates = set(record.get("installedApps") or {}) | set(record.get("quarantinedApps") or {})
            missing_icons = app_icons.needed_packages(con, icon_candidates, body.get("installedAppVersions"))
            if missing_icons:
                reply["missingAppIcons"] = missing_icons
        if "policy" in reply and "studio" in state["home"]:
            from .studio import assigned_apps
            plan=reply.get("studio")
            if plan:
                allowed=assigned_apps(plan["policies"])
                names=plan["appNames"]
                if allowed-names.keys() and con.execute(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='public_apps'").fetchone():
                    names.update((pkg,title) for pkg,title in con.execute("SELECT package,title FROM public_apps")
                                 if pkg in allowed)
        if "addressBook" in reply:
            reply["contactStamp"] = stamp()
            country=state["home"].get("directory",{}).get("country")
            if country:
                reply["contactCountry"]=country
        if lookup[0] == "ticket":
            state["tickets"] = engine.tickets
            update_routes(con,tenant,state)
        con.execute("UPDATE homes SET state=? WHERE tenant=?", (json.dumps(state),tenant))
        con.commit()
        return reply


def sync_icons(db, device, proof, body, now):
    from .service import active
    require(type(body) is dict and type(device) is str and type(proof) is str)
    raw_icons = body.get("appIcons")
    require(isinstance(raw_icons, dict))
    with closing(sqlite3.connect(db, isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        routes(con)
        row = con.execute(
            "SELECT tenant,state FROM routes JOIN homes USING(tenant) WHERE kind='device' AND id=?",
            (device,),
        ).fetchone()
        require(row)
        tenant, state = row[0], json.loads(row[1])
        require(active(state["plan"], now))
        record = state["home"]["devices"].get(device)
        require(
            record
            and record.get("confirmed")
            and not record.get("rollbackDetected")
            and secrets.compare_digest(digest(proof), record["keyHash"])
        )
        saved = app_icons.ingest_icons(con, raw_icons, now, body.get("appVersions"))
        con.commit()
        return {"saved": len(saved), "packages": saved}


def validate_network(dns, vpn):
    from custom_components.kids_phone.policy import valid_app_package
    require(type(dns) is str and dns.isascii() and len(dns)<=253)
    labels=dns.split(".")
    require(len(labels)>1 and labels[-1].isalpha() and len(labels[-1])>=2)
    require(all(re.fullmatch(r"[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?",part) for part in labels))
    require(vpn=="" or valid_app_package(vpn))


def network_status(home, record, now):
    report=record.get("status",{})
    if (record.get("rollbackDetected") or not 0 <= now-record.get("last",0) < 900 or
            type(report.get("revision")) is not int or report["revision"]!=home["revision"]):
        return "pending"
    if (record.get("platform") or "android") == "ios":
        return "matched"
    if report.get("owner") is False:
        return "ordinary"
    if report.get("owner") is not True or record["child"] not in home.get("children",{}):
        return "unknown"
    child=home["children"][record["child"]]
    requested=bool(child["overrides"].get("vpn",home["profiles"][child["profile"]]["vpn"]))
    if report.get("networkJournal") is False:
        return "setup"
    if report.get("networkJournal") is not True:
        return "unknown"
    checks=[report.get("dns"),report.get("networkSetupMatches")]
    configured=report.get("vpnConfigured")
    if type(configured) is bool and configured!=requested:
        return "review"
    if requested:
        checks.append(report.get("vpn"))
    if any(v is False for v in checks):
        return "review"
    if type(configured) is not bool or not all(v is True for v in checks):
        return "unknown"
    return "matched"


def schedule_requests(home):
    from custom_components.kids_phone.policy import reconcile_time_requests
    # A read must never extend, consume or revoke an approval.
    snapshot=dict(home,requests={key:dict(r) for key,r in home["requests"].items() if r["kind"]=="schedule"})
    reconcile_time_requests(snapshot,int(time.time()))
    result={}
    for key,row in snapshot["requests"].items():
        device=home["devices"][row["device"]]
        if not device.get("confirmed") or device.get("rollbackDetected") or row["state"]=="denied":
            continue
        result[key]=dict(child=device["child"], **{k:row[k] for k in
                         ("device","scope","minutes","state","until","revision")})
    return result


def pending_requests(home):
    from custom_components.kids_phone.policy import reconcile_time_requests
    snapshot = dict(home, requests={k: dict(r) for k, r in home["requests"].items()
                                    if r["kind"] in ("time", "app", "schedule", "install")})
    reconcile_time_requests(snapshot, int(time.time()))
    result = {}
    for key, row in snapshot["requests"].items():
        device = home["devices"].get(row["device"])
        if not device or not device.get("confirmed") or device.get("rollbackDetected") or row["state"] == "denied":
            continue
        entry = dict(child=device["child"], kind=row["kind"], device=row["device"],
                     state=row["state"], until=row["until"])
        for opt in ("scope", "package", "minutes", "revision"):
            if opt in row:
                entry[opt] = row[opt]
        result[key] = entry
    for dev_id, device in home["devices"].items():
        if not device.get("confirmed") or device.get("rollbackDetected"):
            continue
        for pkg, label in (device.get("quarantinedApps") or {}).items():
            result[f"q:{dev_id}:{pkg}"] = {
                "child": device["child"],
                "kind": "quarantine",
                "device": dev_id,
                "package": pkg,
                "label": label,
                "state": "pending",
                "until": int(time.time()) + 86400 * 7,
            }
    return result


def unlocks(home, approved=False):
    from custom_components.kids_phone.policy import parent_requests
    wanted = "approved" if approved else "pending"
    return {key:{k:v for k,v in row.items() if k!="state"}
            for key,row in parent_requests(home,int(time.time())).items() if row["state"]==wanted}


def summary(home, now):
    result = {}
    for device, record in home["devices"].items():
        if not record["confirmed"] and record["expires"] <= now:
            continue
        report = record.get("status",{})
        platform = record.get("platform") or "android"
        if not record["confirmed"]:
            label = "Awaiting code"
        elif record.get("rollbackDetected"):
            label = "Recovery required"
        elif not 0 <= now - record.get("last",0) < 900:
            label = "Waiting for a recent report"
        elif type(report.get("revision")) is not int or report["revision"] != home["revision"]:
            label = "Settings pending"
        elif report.get("parent") is True:
            label = "Parent mode"
        elif platform == "ios":
            st_auth = record.get("screenTimeAuth")
            if st_auth == "approved" and report.get("managed") is True:
                label = "Screen Time protected"
            elif st_auth == "approved":
                label = "Screen Time authorized"
            else:
                label = "Screen Time setup needed"
        elif report.get("owner") is False:
            label = "Ordinary install · kids can leave the launcher"
        elif (all(report.get(k) is True for k in ("owner","managed","home","kiosk","activityGuard","systemGuard"))
              and report.get("parent") is False and report.get("lockInterrupted") is False):
            label = "Phone reported a locked kiosk"
        else:
            label = "Kiosk safeguards unconfirmed"
        result[device] = dict(
            child=record["child"],
            confirmed=record["confirmed"],
            status=label,
            model=record.get("model") or "",
            platform=platform,
            last=record.get("last", 0) if record["confirmed"] else 0,
        )
        if record["confirmed"]:
            if platform == "ios":
                result[device]["screenTimeAuth"] = record.get("screenTimeAuth") or ""
                result[device]["screenTimeMode"] = record.get("screenTimeMode") or ""
            result[device]["network"]=network_status(home,record,now)
            result[device]["isOwner"] = report.get("owner") is True
            result[device]["inParentMode"] = report.get("parent") is True
            result[device]["managedKiosk"] = report.get("managed") is True
            result[device]["lockInterrupted"] = report.get("lockInterrupted") is True
            result[device]["hasPin"] = bool(record.get("hasPin", True))
            result[device]["pinKind"] = record.get("pinKind") or "pin"
            result[device]["activePolicy"] = record.get("activePolicy") or ""
            pending_labels = []
            cmd_labels = {
                "set_recovery_pin": "New Parent Unlock PIN queued for next check-in",
                "unlock_parent_mode": "Parent Mode unlock queued for next check-in",
                "lock_kids_mode": "Lock into Kids Mode queued for next check-in",
                "release_kiosk": "Kiosk pause queued for next check-in",
                "remove_device_owner": "Protection removal queued for next check-in",
                "locate_now": "Live GPS check queued",
            }
            for cmd in (record.get("pendingCommands") or []):
                if cmd.get("expiresAt") and cmd["expiresAt"] <= now:
                    continue
                lbl = cmd_labels.get(cmd.get("kind"))
                if lbl and lbl not in pending_labels:
                    pending_labels.append(lbl)
            result[device]["pendingActions"] = pending_labels
            if not record.get("rollbackDetected"):
                result[device]["installedApps"]=dict(record.get("installedApps") or {})
                result[device]["quarantinedApps"]=dict(record.get("quarantinedApps") or {})
            current=(not record.get("rollbackDetected") and 0 <= now-record.get("last",0) < 900 and
                     type(report.get("revision")) is int and report["revision"]==home["revision"])
            # A download request reports the previous revision. Only a subsequent
            # report can confirm receipt, independently of kiosk readiness.
            result[device]["settingsReceipt"] = (
                "hold" if record.get("rollbackDetected") else
                "missing" if type(report.get("revision")) is not int else
                "pending" if report["revision"] != home["revision"] else
                "current" if current else "stale")
            result[device]["dialerReady"] = (report["dialerReady"] if current and
                type(report.get("dialerReady")) is bool else None)
            result[device]["scheduleExceptions"]=current and report.get("scheduleExceptions") is True
            result[device]["scheduleBreaks"]=current and report.get("scheduleBreaks") is True
            if report.get("owner") is True:
                incoming=report.get("phoneStateAccess")
                result[device]["phoneStateAccess"]=incoming if current and type(incoming) is bool else None
                access=report.get("exactAlarms")
                result[device]["timerAccess"]=access if current and type(access) is bool else None
            if report.get("locationAccess") in ("background", "foreground", "denied"):
                result[device]["locationAccess"] = report["locationAccess"]
        if record["confirmed"] and not record.get("rollbackDetected") and record["child"] in home.get("studio",{}).get("assignments",{}):
            studio=recent_report(record,now)
            if studio.get("revision")==home["revision"]:
                result[device]["studioStatus"]=studio
            else:
                result[device]["status"]+=" · Schedule unconfirmed. Check Agent version and sync."
    return result
