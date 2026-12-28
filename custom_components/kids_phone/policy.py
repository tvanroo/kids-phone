"""Household policy and device lifecycle. All persisted values are JSON primitives."""
from copy import deepcopy
from . import directory
import hashlib
import math
import re
import secrets
import time
from urllib.parse import urlsplit

# Both family archive readers must accept the same child overrides.
PORTABLE_OVERRIDES = frozenset(("breaks","apps","weekdayStart","weekendStart","end","texting","dns","vpn",
                                "onlineMinutes","offlineMinutes"))
PRESETS = ("Young Kids", "Older Kids", "Teens")
RIGHTS = ("manage", "profiles", "unlock", "location", "updates", "devices", "contacts")
STUDIO_RIGHTS = frozenset(("manage","profiles","contacts","devices"))
REQUESTS = ("time", "app", "contact", "install", "schedule")
PACKAGE = re.compile(r"[A-Za-z]\w*(?:\.[A-Za-z]\w*)+")
NUMBER = re.compile(r"\+[1-9][0-9]{7,14}")
APP_STORES = frozenset((
    "com.android.vending",
    "com.sec.android.app.samsungapps",
    "com.amazon.venezia",
    "com.huawei.appmarket",
    "com.xiaomi.mipicks",
    "org.fdroid.fdroid",
))

SAFE_BASELINE_APPS = {
    "com.google.android.dialer": "allow",
    "com.samsung.android.dialer": "allow",
    "com.google.android.apps.messaging": "allow",
    "com.samsung.android.messaging": "allow",
    "com.google.android.deskclock": "allow",
    "com.sec.android.app.clockpackage": "allow",
    "com.google.android.calculator": "allow",
    "com.sec.android.app.popupcalculator": "allow",
    "com.google.android.contacts": "allow",
    "com.samsung.android.app.contacts": "allow",
    "com.google.android.calendar": "allow",
    "com.samsung.android.calendar": "allow",
    "com.google.android.GoogleCamera": "allow",
    "com.sec.android.app.camera": "allow",
    "com.google.android.apps.photos": "allow",
    "com.sec.android.gallery3d": "allow",
}

def preset(i):
    minutes = {"time": [15,30,30][i], "app": [15,15,30][i]}
    enabled = (("time",), ("time","app","contact"), REQUESTS)[i]
    return {
        "weekday": [60,90,120][i], "weekend": [90,120,180][i],
        "individual": [30,60,0][i], "weekdayStart": "15:00", "weekendStart": "08:00",
        "end": ["19:30","20:30","22:00"][i], "warnings": [5,1], "breaks": [],
        "offlineMinutes": 15, "onlineMinutes": 15, "bonus": [15,30,30][i],
        "requests": {key: {"enabled": key in enabled, "cooldown": 30, "expires": 30,
            "permanent": False, "minutes": minutes.get(key,15)}
            for key in REQUESTS},
        "texting": "approved",
        "media": {key:False for key in ("pictures","video","files","groups","links","delete")},
        "apps": dict(SAFE_BASELINE_APPS), "appMinutes": {}, "dns": "family.cloudflare-dns.com", "vpn": "",
        "school": {"zone": "", "start":"08:00","end":"15:00"},
        "zones": [], "staleMinutes": 30
    }

def initial(owner):
    return {"profiles": {name:preset(i) for i,name in enumerate(PRESETS)},
        "permissions":{owner:list(RIGHTS)}, "children":{}, "family":[], "devices":{},
        "revision":1, "requests":{}, "events":[]}

def require(condition):
    if not condition:
        raise ValueError("Invalid setting or expired request")

def label(value):
    require(isinstance(value,str) and 0 < len(value.strip()) <= 64 and not value.startswith("_"))
    return value.strip()

def numbers(values):
    require(isinstance(values,list) and len(values)<=500)
    require(all(isinstance(x,str) and NUMBER.fullmatch(x) for x in values))
    return sorted(set(values))

def merge(base, patch):
    require(type(patch) is dict and patch.keys() <= base.keys())
    result = deepcopy(base)
    for k,v in patch.items():
        require(type(v) is type(base[k]))
        result[k] = merge(base[k],v) if isinstance(v,dict) and k not in ("apps","appMinutes") else deepcopy(v)
    return result

def validate_portable_overrides(values):
    require(type(values) is dict and values.keys() <= PORTABLE_OVERRIDES | {"requests"})
    if "requests" in values:
        requests=values["requests"]
        require(type(requests) is dict and set(requests)=={"schedule"})
        rule=requests["schedule"]
        require(type(rule) is dict and rule and rule.keys() <= {"enabled","minutes","expires","cooldown"})
        for key,value in rule.items():
            require(type(value) is bool if key=="enabled" else
                    type(value) is int and 1<=value<=(60 if key=="minutes" else 1440))


def validate_breaks(breaks):
    """Each day uses half-open local clock intervals. Adjacent breaks may touch."""
    require(type(breaks) is list and len(breaks)<=14)
    intervals={day:[] for day in range(1,8)}
    for rule in breaks:
        require(type(rule) is dict and rule.keys()=={"days","start","end"})
        days=rule["days"]
        require(type(days) is list and 1<=len(days)<=7)
        require(all(type(day) is int and 1<=day<=7 for day in days))
        require(days==sorted(set(days)))
        start,end=rule["start"],rule["end"]
        for value in (start,end):
            require(type(value) is str and re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]",value))
        require(start<end)
        for day in days:
            require(all(end<=a or start>=b for a,b in intervals[day]))
            intervals[day].append((start,end))


def valid_app_package(pkg):
    return (type(pkg) is str and len(pkg)<=255 and pkg.isascii()
            and PACKAGE.fullmatch(pkg) is not None and not pkg.startswith("org.kidsphone."))


def validate(p):
    require(p.get("texting","approved") in ("approved", "receive", "off"))
    validate_breaks(p.get("breaks",[]))
    limits=p.get("appMinutes",{})
    require(type(limits) is dict and len(limits)<=200)
    for package,minutes in limits.items():
        require(valid_app_package(package) and type(minutes) is int and 0<=minutes<=1440)
    for k in ("weekday","weekend","individual","bonus","onlineMinutes","offlineMinutes","staleMinutes"):
        require((0 if k=="individual" else 1) <= p[k] <= 1440)
    for t in (p['weekdayStart'],p['weekendStart'],p['end'],p['school']['start'],p['school']['end']):
        require(re.fullmatch(r"(?:[01]\d|2[0-3]):[0-5]\d", t))
    require(p["weekdayStart"] < p["end"] and p["weekendStart"] < p["end"])
    require(p["school"]["start"] < p["school"]["end"])
    require(all(type(n) is int and 0<n<=1440 for n in p["warnings"]))
    require(re.fullmatch(r"(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,63}",p["dns"]))
    require(not p["vpn"] or PACKAGE.fullmatch(p["vpn"]))
    require(len(p["apps"])<=200)
    for pkg,mode in p["apps"].items():
        require(valid_app_package(pkg))
        require(mode in ("allow","hide","block","ask","install"))
        if pkg in APP_STORES and mode in ("allow", "ask"):
            raise ValueError("App stores stay blocked in Kids Mode")
    for rule in p["requests"].values():
        require(all(1<=rule[k]<=1440 for k in ("cooldown","expires","minutes")))
    require(len(p["zones"])<=100)
    for zone in p["zones"]:
        require(re.fullmatch(r"zone\.\w+",zone))
    require(not p["school"]["zone"] or p["school"]["zone"] in p["zones"])
    return p

def child_settings(profile,overrides,*,legacy_wire=False):
    # A reset or switch may use a new profile with legacy child overrides.
    require(type(overrides) is dict)
    if "explicitFilter" in overrides and (not legacy_wire or "explicitFilter" not in profile):
        overrides=overrides.copy()
        overrides.pop("explicitFilter",None)
    if "texting" not in profile and (not legacy_wire or "texting" in overrides):
        profile=dict(profile, texting="approved")
    settings=merge(profile,overrides)
    if not legacy_wire:
        settings.pop("explicitFilter",None)
    settings["apps"]={**profile["apps"],**settings["apps"]}
    if "appMinutes" in profile:
        settings["appMinutes"]={**profile["appMinutes"],**settings["appMinutes"]}
    return validate(settings)


def effective(state,child,*,legacy_wire=False):
    c=state["children"][child]
    profile=state["profiles"][c["profile"]]
    settings=child_settings(profile,c["overrides"],legacy_wire=legacy_wire)
    allowed=sorted(set(state["family"]+c["numbers"]))
    mode=settings.get("texting","approved")
    if mode!="approved" or child in state.get("textPlans",{}):
        settings["requests"]["contact"]["enabled"]=False
    if mode=="off":
        # Rotating the grant on return prevents skipped offline revisions from
        # restoring messages sent before or during the disabled period.
        allowed=[]
    result=dict(settings, schema=1, revision=state["revision"], numbers=allowed)
    # Old stores keep their original wire representation until the first edit.
    # Never infer uninterrupted approval from a phone's last observed revision.
    if "approvalPeriods" in state:
        previous=state["approvalPeriods"].get(child,{})
        result["approvalPeriods"]={number:previous[number] for number in allowed if number in previous}
    return result


def refresh_approval_periods(state):
    """Preserve each uninterrupted grant across edits, even with offline devices."""
    periods={}
    for child in state["children"]:
        policy=effective(state,child)
        current=policy.get("approvalPeriods",{})
        for number in policy["numbers"]:
            if number not in current:
                # Distinct from legacy small revision counters and safe for JSON integers.
                current[number]=(1 << 51) | secrets.randbits(51)
        periods[child]=current
    state["approvalPeriods"]=periods


def attach_boundary(reply, lookup):
    policy=reply.get("policy",{})
    permitted=set(policy.get("zones",[]))
    if "textPlan" in policy:
        selected={rule["zone"] for rule in policy["textPlan"]["rules"]}
        reply["textBoundaries"]={z:value for z in selected & permitted
                                 if (value:=zone_boundary(z,lookup))}
    zone=policy.get("school",{}).get("zone")
    if zone and zone in permitted and (value:=zone_boundary(zone,lookup)):
        reply["boundary"]=value


def zone_boundary(zone,lookup):
    state=lookup(zone)
    if state is None or state.state in ("unknown","unavailable"): return
    attrs=state.attributes
    values={k:attrs.get(k) for k in ("latitude","longitude","radius")}
    if not all(type(v) in (int,float) and math.isfinite(v) for v in values.values()): return
    if abs(values["latitude"])>90 or abs(values["longitude"])>180 or values["radius"]<=0: return
    return dict(id=zone,**values)


def report_health(last, now, minutes):
    if last is None:
        return "missing"
    if last > now+60:
        return "clock mismatch"
    return "stale" if now-last > minutes*60 else "recent"


def companion_health(tracker, sensors, lookup, minutes, now):
    """Project freshness only. Values, attributes and coordinates stay in Home Assistant."""
    def summary(entity):
        state=lookup(entity)
        if state is None or state.state in ("unknown","unavailable"):
            return {"status":"unavailable"}
        last=int(state.last_reported.timestamp())
        return {"status":report_health(last,now,minutes),"last":last}
    return {"tracker":summary(tracker),"sensors":[summary(key) for key in sorted(sensors)]}


def authorize(state, user, permission):
    if permission not in state["permissions"].get(user,[]):
        raise PermissionError

def digest(s):
    return hashlib.sha256(s.encode()).hexdigest()

def endpoint(value):
    url=urlsplit(value)
    require(url.scheme=="https" and url.hostname and url.username is None and url.password is None
            and not any(ch.isspace() or ch==chr(92) for ch in value) and url.port!=0
            and not url.query and not url.fragment and url.path in ("","/"))
    return value.rstrip("/")

APP_STATES = frozenset({
    "missing", "protected", "suspended", "external", "failed", "parent",
    "limited", "hidden", "allowed", "paused", "unprepared", "reserved",
})


SMS_PERMISSIONS = frozenset({"smsRead", "smsReceive", "smsSend"})

BOOLEAN_REPORTS = SMS_PERMISSIONS | frozenset({
    "owner", "sms", "home", "kiosk", "dns", "vpn", "networkJournal", "networkSetupMatches", "vpnConfigured", "usage",
    "managed", "parent", "exactAlarms", "lockInterrupted", "dialerReady", "phoneStateAccess", "activityGuard", "systemGuard", "pairedUpdates", "scheduleBreaks", "appMinutes", "appPause", "timeReward", "scheduleExceptions", "textPlans", "textingModes", "contactRequests", "appRequests", "installRequests",
})


def reported_settings(status, *, include_sms=True):
    """Keep absent settings unknown. Numeric values cannot attest a guard."""
    fields = BOOLEAN_REPORTS if include_sms else BOOLEAN_REPORTS - SMS_PERMISSIONS
    return {k:v for k,v in status.items()
            if (k in fields and type(v) is bool)
            or (k in ("revision", "agent", "launcher") and type(v) is int and 0 <= v < 2**53)}


def agent_texting(raw):
    """Mode selected by the Agent, independent of SMS grants or delivery."""
    if (raw.get("parent") is False and raw.get("textingModes") is True
            and raw.get("agentTexting") in ("approved", "receive", "off")):
        return raw["agentTexting"]
    return None


def phone_observation(raw, rights, policy, health):
    """Use the same permission and freshness filters for reads and live reports."""
    if raw is None:
        return {"status": None}
    status = reported_settings(raw, include_sms="contacts" in rights)
    view = {"status": status}
    if ("contacts" in rights and health=="recent" and status.get("revision")==policy["revision"]
            and status.get("sms") is True and type(raw.get("smsLine")) is bool):
        status["smsLine"]=raw["smsLine"]
    if ("contacts" in rights and health=="recent" and status.get("revision")==policy["revision"]
            and (mode:=agent_texting(raw))):
        status["agentTexting"]=mode
    if "manage" in rights and "profiles" in rights and (apps := app_report(raw, policy)):
        status["apps"] = apps
    if "location" in rights and policy["school"]["zone"] and status.get("owner") is True:
        view["schoolConfigured"] = True
        if (type(raw.get("schoolAccess")) is bool and status.get("revision")==policy["revision"]
                and health=="recent"):
            status["schoolAccess"] = raw["schoolAccess"]
    return view


def clean_installed_apps(raw):
    """Sanitize optional launchable-app inventory sent by a paired phone."""
    if not isinstance(raw, dict):
        return {}
    result = {}
    for pkg in sorted(raw):
        if len(result) >= 200:
            break
        if (not valid_app_package(pkg) or pkg in APP_STORES
                or pkg == "app.familyphone" or pkg.startswith("org.kidsphone.")):
            continue
        label = raw[pkg]
        if type(label) is not str:
            continue
        cleaned = " ".join(label.split())
        if 1 <= len(cleaned) <= 80 and cleaned.isprintable():
            result[pkg] = cleaned
    return result


def app_report(status, policy):
    """Accept only current, configured package observations within the agent limit."""
    if type(status.get("revision")) is not int or status["revision"] != policy["revision"]:
        return {}
    reported = status.get("apps")
    if not isinstance(reported, dict):
        return {}
    result = {}
    for package in sorted(policy["apps"])[:40]:
        value = reported.get(package)
        if isinstance(value, str) and value in APP_STATES:
            result[package] = value
    return result


APK_RIGHTS = frozenset({"manage","profiles","updates","devices"})
REVIEW_RIGHTS = frozenset({"manage", "profiles", "unlock"})
SCOPED_RIGHTS = {
    "schedule": REVIEW_RIGHTS, "app": REVIEW_RIGHTS,
    "contact": REVIEW_RIGHTS | {"contacts"}, "install": REVIEW_RIGHTS | APK_RIGHTS,
}
REQUEST_TARGET = {"schedule": "scope", "contact": "number", "app": "package", "install": "package"}
REQUEST_SUPPORT = {"schedule": "scheduleExceptions", "contact": "contactRequests",
                   "app": "appRequests", "install": "installRequests"}
TIMED_REQUESTS = ("time", *SCOPED_RIGHTS)


def schedule_scope(policy, scope):
    return scope in ("early", "late") or scope in [
        f"break:{i}" for i in range(len(policy.get("breaks", [])))
    ]


def eligible_package(policy, package):
    return (valid_app_package(package)
            and not package.startswith("io.homeassistant.companion.android")
            and package not in (*APP_STORES, "com.android.settings", "com.google.android.gm",
                                "com.google.android.gm.lite", policy["vpn"]))


def install_target(policy, package):
    return (eligible_package(policy, package)
            and policy["apps"].get(package) == "install"
            and package in sorted(policy["apps"])[:40])


def parent_requests(state, now):
    """Only confirmed phones within the original local approval window."""
    result = {}
    for key, request in state["requests"].items():
        if (request["kind"] != "unlock" or request["state"] not in ("pending","approved")
                or not now < request["until"] <= now+120):
            continue
        device = request["device"]
        phone = state["devices"].get(device)
        if not phone or not phone["confirmed"] or phone.get("rollbackDetected"):
            continue
        child = phone["child"]
        if child not in state["children"]:
            continue
        limit = effective(state,child)["onlineMinutes"]
        if request["state"]=="approved" and (request["minutes"]>limit or
                "unlock" not in state["permissions"].get(request.get("issuer"),())):
            continue
        result[key] = dict(device=device, child=child, until=request["until"],
                           minutes=min(request["minutes"],limit), state=request["state"])
    return result


def reconcile_time_requests(state, now):
    """An accepted ID can never refresh its own expiry or renew an allowance."""
    for rid, req in list(state["requests"].items()):
        kind = req["kind"]
        if kind in ("unlock", "time") and req["state"] == "approved":
            rights = state["permissions"].get(req.get("issuer"), ())
            if kind == "unlock":
                phone = state["devices"].get(req["device"])
                if ("unlock" not in rights or not phone or not phone["confirmed"] or phone.get("rollbackDetected")
                        or type(req.get("minutes")) is not int
                        or not 1 <= req["minutes"] <= effective(state, phone["child"])["onlineMinutes"]):
                    # A subsequent increase must not revive an earlier approval.
                    req.update(state="expired", minutes=0)
                continue
            if not {"manage", "unlock"}.issubset(rights):
                del state["requests"][rid]
                continue
        if kind not in TIMED_REQUESTS:
            continue
        device = state["devices"].get(req["device"])
        if not device or req["until"] <= now or req.get("created", now + 1) > now:
            del state["requests"][rid]
            continue
        policy = effective(state, device["child"])
        rule = policy["requests"][kind]
        if kind in SCOPED_RIGHTS and (
            req.get("revision") != policy["revision"]
            or (kind == "schedule" and not schedule_scope(policy, req.get("scope")))
            or (kind == "app" and (
                not valid_app_package(req.get("package"))
                or policy["apps"].get(req["package"]) != "ask"
            ))
            or (kind == "install" and (
                not install_target(policy, req.get("package"))
                or (req["state"] == "pending" and
                    app_report(device.get("status") or {}, policy).get(req["package"]) not in (None, "missing"))
            ))
            or (kind == "contact" and (
                type(req.get("number")) is not str or not NUMBER.fullmatch(req["number"])
                or req["number"] in policy["numbers"]
                or directory.waiting(state, device["child"], req["number"])
            ))
            or not 0 <= req["minutes"] <= 60
            or (req["state"] == "approved" and
                not SCOPED_RIGHTS[kind].issubset(state["permissions"].get(req.get("issuer"), ())))
        ):
            del state["requests"][rid]
            continue
        if req["state"] == "denied":
            continue
        if not rule["enabled"]:
            del state["requests"][rid]
        elif req["state"] == "pending":
            req["minutes"] = min(req["minutes"], rule["minutes"])
            req["until"] = min(req["until"], req["created"] + 60 * rule["expires"])
            if req["until"] <= now:
                del state["requests"][rid]
        elif (req["state"] != "approved" or req["minutes"] > rule["minutes"]
              or req.get("approvedAt", now + 1) > now
              or req["until"] != req["approvedAt"] + req["minutes"] * 60):
            del state["requests"][rid]


def timed_response(state, device, body, policy, now, reply, kind):
    """Return a device-only grant independently of polling for any request."""
    record = state["devices"][device]
    history = kind + "History"
    seen = record.get(history, {})
    if kind == "time" and history in record:
        seen = record[history] = {key: until for key, until in seen.items() if until > now}
    existing = next(((key, req) for key, req in state["requests"].items()
                     if req["device"] == device and req["kind"] == kind), None)
    reply["serverTime"] = now
    if existing and existing[1]["state"] == "approved":
        key, grant = existing
        fields = ("minutes", "until")
        if kind in SCOPED_RIGHTS:
            fields += (REQUEST_TARGET[kind], "revision")
        reply[kind + "Grant"] = dict(id=key, **{field:grant[field] for field in fields})
    if "request" not in body or body.get("kind") != kind:
        return
    rid = body["request"]
    require(isinstance(rid, str) and re.fullmatch("[a-f0-9]{32}", rid))
    rule = policy["requests"][kind]
    decision = dict(id=rid, device=device, kind=kind, minutes=0, until=now)
    if kind in SCOPED_RIGHTS:
        field = REQUEST_TARGET[kind]
        target = body.get(field)
        if kind == "schedule":
            require(type(target) is str and re.fullmatch(r"early|late|break:(?:[0-9]|1[0-3])", target))
        elif kind == "contact":
            require(type(target) is str and NUMBER.fullmatch(target))
        elif kind in ("app", "install"):
            require(valid_app_package(target))
        decision[field] = target
        decision["revision"] = policy["revision"]
        if existing and existing[0] == rid:
            require(existing[1][field] == target)
    reward = state.get("rewardRules", {}).get(record["child"], {})
    start = reward.get("start", 0)
    if (kind == "time" and start and not reward.get("stale") and not reward.get("expired")
            and reward["revision"] == state["revision"] and start <= now < start + 60 * reward["minutes"]):
        decision.update(state="busy", until=start + 60 * reward["minutes"])
    elif not rule["enabled"]:
        decision["state"] = "disabled"
    elif existing and existing[0] == rid:
        decision.update(existing[1])
        decision.pop("issuer", None)
    elif digest(rid) in seen:
        decision["state"] = "expired"
    elif existing:
        decision["state"] = "cooldown" if existing[1]["state"] == "denied" else "busy"
        decision["until"] = existing[1]["until"]
    else:
        require(rid not in state["requests"])
        minutes = rule["minutes"]
        if kind in SCOPED_RIGHTS:
            status = body.get("status", {})
            feature = REQUEST_SUPPORT[kind]
            require(status.get(feature) is True
                    and type(status.get("revision")) is int
                    and status["revision"] == policy["revision"])
            if kind == "schedule":
                require(schedule_scope(policy, target))
            elif kind == "contact":
                require(target not in policy["numbers"] and not directory.waiting(state, record["child"], target))
            elif kind == "app":
                require(policy["apps"].get(target) == "ask")
            elif kind == "install":
                # The handoff never supplies APK bytes, an install claim or launch rights.
                require(install_target(policy, target) and app_report(status, policy).get(target) == "missing")
            minutes = min(minutes, 60)
        decision.update(state="pending", created=now, minutes=minutes,
                        until=now + 60 * rule["expires"])
        state["requests"][rid] = {k: v for k, v in decision.items() if k != "id"}
        # Keep only the digest after expiry. Scoped IDs are retired for the
        # enrollment lifetime so retries cannot target a new scope or number.
        seen[digest(rid)] = now + 30 * 86400 if kind == "time" else True
        record[history] = seen
    reply["decision"] = decision


APK_FIELDS = ("package","version","sha256","signer")
PLATFORM_FIELDS = ("version","agentSha256","launcherSha256","signer")
INSTALL_FIELDS = {"apkApproval": APK_FIELDS, "platformApproval": PLATFORM_FIELDS}


def eligible_platform(device, candidate):
    version = candidate.get("version")
    report = device.get("status") or {}
    return (
        report.get("pairedUpdates") is True
        and type(version) is int and 0 < version <= 2_100_000_000
        and all(type(report.get(k)) is int and 0 < report[k] < version
                for k in ("agent","launcher"))
        and all(type(candidate.get(k)) is str and re.fullmatch("[a-f0-9]{64}",candidate[k])
                for k in ("agentSha256","launcherSha256","signer"))
        and candidate["agentSha256"] != candidate["launcherSha256"]
    )


def eligible_apk(p, candidate):
    package = candidate.get("package")
    version = candidate.get("version")
    return (
        eligible_package(p, package)
        and p["apps"].get(package) in ("hide", "install")
        and type(version) is int and 0 < version < 2**53
        and all(type(candidate.get(k)) is str and re.fullmatch("[a-f0-9]{64}",candidate[k])
                for k in ("sha256","signer"))
    )


def missing_for_install(device, policy, package, now):
    status=device.get("status") or {}
    return (status.get("installRequests") is True
            and report_health(device.get("last"),now,policy["staleMinutes"])=="recent"
            and app_report(status,policy).get(package)=="missing")


def live_handoff(state, device, policy, package, now):
    """Match an approved child request independently of the parent's exact APK approval."""
    rule = policy["requests"]["install"]
    if rule["enabled"] and install_target(policy, package) and missing_for_install(device, policy, package, now):
        for rid, req in state["requests"].items():
            if (req["kind"] == "install" and req["state"] == "approved"
                    and state["devices"].get(req["device"]) is device
                    and req.get("revision") == policy["revision"] and req.get("package") == package
                    and SCOPED_RIGHTS["install"].issubset(state["permissions"].get(req.get("issuer"), ()))
                    and 0 < req["minutes"] <= min(rule["minutes"], 60)
                    and req.get("approvedAt", now + 1) <= now < req["until"]
                    and req["until"] == req["approvedAt"] + 60 * req["minutes"]):
                return rid
    return None


def authorized_artifact(state, device, policy, grant, now):
    if not eligible_apk(policy, grant):
        return False
    if policy["apps"][grant["package"]] == "hide":
        return "handoff" not in grant
    return (SCOPED_RIGHTS["install"].issubset(state["permissions"].get(grant["issuer"], ()))
            and type(grant.get("handoff")) is str
            and grant["handoff"] == live_handoff(state, device, policy, grant["package"], now))


def current_install(state, device, policy, now, field):
    """Recheck an approval on each delivery and expose only validated wire fields."""
    grant = device.get(field)
    if grant is None:
        return None
    if (not device["confirmed"] or type(grant) is not dict
            or type(grant.get("issuer")) is not str
            or not APK_RIGHTS.issubset(state["permissions"].get(grant["issuer"], ()))
            or type(grant.get("revision")) is not int or grant["revision"] != policy["revision"]
            or type(grant.get("until")) is not int or not now < grant["until"] <= now + 900
            or type(grant.get("id")) is not str or not re.fullmatch("[a-f0-9]{32}",grant["id"])
            or not (eligible_platform(device,grant) if field=="platformApproval" else authorized_artifact(state,device,policy,grant,now))):
        device.pop(field,None)
        return None
    return {key:grant[key] for key in (*INSTALL_FIELDS[field],"id","revision","until")}


def change_install(state, user, args, now, field):
    if not APK_RIGHTS.issubset(state["permissions"].get(user, ())):
        raise PermissionError
    required = {"device","expectedRevision"}
    require(type(args.get("expectedRevision")) is int and args["expectedRevision"] == state["revision"])
    require(type(args.get("device")) is str and args["device"] in state["devices"])
    device = state["devices"][args["device"]]
    require(device["confirmed"] and not device.get("rollbackDetected"))
    if "cancel" in args:
        require(set(args) == required | {"cancel","id"} and args["cancel"] is True)
        approval = current_install(state, device, effective(state,device["child"]), now, field)
        require(approval is not None and args["id"] == approval["id"])
        if "handoff" in device[field]:
            authorize(state, user, "unlock")
        del device[field]
        return
    policy = effective(state,device["child"])
    require(eligible_platform(device,args) if field=="platformApproval" else eligible_apk(policy,args))
    handoff = None
    until = now + 900
    if field == "apkApproval" and policy["apps"][args["package"]] == "install":
        authorize(state, user, "unlock")
        handoff = live_handoff(state, device, policy, args["package"], now)
        required.add("expectedHandoff")
        require(handoff is not None and args.get("expectedHandoff")==handoff)
        until = min(until, state["requests"][handoff]["until"])
    require(set(args) == required.union(INSTALL_FIELDS[field]))
    for pending in INSTALL_FIELDS:
        require(current_install(state,device,policy,now,pending) is None)
    device[field] = {
        **{key:args[key] for key in INSTALL_FIELDS[field]},
        "issuer":user, "id":secrets.token_hex(16), "until":until, "revision":state["revision"],
        **({"handoff":handoff} if handoff else {}),
    }


def restricted_zones(settings, rights, can_read_zone):
    return any("location" not in rights or (can_read_zone and not can_read_zone(zone))
               for zone in settings.get("zones", ()))


class Household:
    def __init__(self,state):
        self.state=state
        self.tickets={}

    def admin(self,user,op,args,*,can_read_zone=None,zone_exists=None):
        s=self.state
        def restricted(settings):
            return restricted_zones(settings, s["permissions"].get(user,()), can_read_zone)

        def check(settings, *, assigning=False):
            if restricted(settings) or (assigning and missing(settings)):
                raise PermissionError

        def missing(settings):
            return zone_exists and any(not zone_exists(z) for z in settings["zones"])

        right={"studio":"profiles","text_plan":"profiles","directory":"contacts","companion":"devices","family":"contacts","profile":"profiles","child":"manage","pair":"devices",
               "confirm":"devices","revoke":"devices","permissions":"manage","decision":"unlock","withdraw_unlock":"unlock",
               "platform_approval":"updates","apk_approval":"updates","update":"updates","preview":"profiles","reset":"profiles"}.get(op)
        if op=="read":
            rights=s["permissions"].get(user,[])
            if not rights: raise PermissionError
            response={"rights":rights,"revision":s["revision"],"children":{},"devices":{}}
            if "profiles" in rights or "manage" in rights:
                response["profiles"]=s["profiles"]
            if "contacts" in rights:
                response.update(family=s["family"],directory=directory.book(s),suggestions=s.get("suggestions",{}))
            if STUDIO_RIGHTS.issubset(rights):
                from . import studio
                assignments=s.get("studio",{}).get("assignments",{})
                observed_at=int(time.time())
                reports={device:d["studioStatus"] for device,d in s["devices"].items()
                         if d["confirmed"] and not d.get("rollbackDetected") and d["child"] in assignments
                         and studio.recent_report(d,observed_at).get("revision")==s["revision"]}
                response.update(studio=s.get("studio") or studio.defaults(), catalog=studio.CATALOG,
                                controls=list(studio.CONTROLS), groups=directory.book(s)["groups"],
                                studioReports=reports)
            if "manage" in rights: response["permissions"]=s["permissions"]
            for name,c in s["children"].items():
                visible={"profile":c["profile"]}
                if "manage" in rights and "profiles" in rights: visible["overrides"]=c["overrides"]
                if "contacts" in rights: visible["numbers"]=c["numbers"]
                if {"contacts","profiles","location"}.issubset(rights):
                    settings=effective(s,name)
                    plan=s.get("textPlans",{}).get(name)
                    prior={"zones":[r["zone"] for r in plan["rules"] if r["zone"]]} if plan else {}
                    if not restricted(settings) and not restricted(prior):
                        visible["textZones"]=settings["zones"]
                        visible["textPlan"]=plan
                response["children"][name]=visible
            now=int(time.time())
            for device,d in s["devices"].items():
                if not d["confirmed"] and d["expires"]<=now: continue
                info={k:d.get(k) for k in ("child","confirmed","last","status")}
                if d.get("rollbackDetected"):
                    info["rollbackDetected"]=True
                status=d.get("status")
                if not d["confirmed"] and status is not None:
                    info["status"]=reported_settings(status, include_sms="contacts" in rights)
                if d["confirmed"]:
                    policy=effective(s,d["child"])
                    if "contacts" in rights:
                        info["textingMode"]=policy["texting"]
                    if "profiles" in rights:
                        info["appMinutesConfigured"]=bool(policy.get("appMinutes"))
                    if "manage" in rights and "profiles" in rights:
                        info["requestedApps"]=policy["apps"]
                        info["vpnRequested"]=bool(policy["vpn"])
                        info["breaksConfigured"]=bool(policy.get("breaks"))
                        info["scheduleRequestsConfigured"]=policy["requests"]["schedule"]["enabled"]
                        info["appRequestsConfigured"]=(policy["requests"]["app"]["enabled"]
                                                       and "ask" in policy["apps"].values())
                        info["installRequestsConfigured"]=(policy["requests"]["install"]["enabled"]
                                                           and "install" in policy["apps"].values())
                        info["contactRequestsConfigured"]=policy["requests"]["contact"]["enabled"]
                    if APK_RIGHTS.issubset(rights):
                        claim=d.get("lastPlatformClaim")
                        if (isinstance(claim,dict) and type(claim.get("version")) is int
                                and 0<claim["version"]<=2_100_000_000 and type(claim.get("at")) is int
                                and now-2592000<claim["at"]<=now):
                            info["lastPlatformClaim"]={"version":claim["version"],"at":claim["at"],
                                                       "reported":claim.get("reported") is True}
                        for field in INSTALL_FIELDS:
                            if grant:=current_install(s,d,policy,now,field):
                                if "handoff" not in d[field] or "unlock" in rights:
                                    info[field]=grant
                    minutes=policy["staleMinutes"]
                    info["freshness"]=report_health(d.get("last"),now,minutes)
                    info["staleMinutes"]=minutes
                    info.update(phone_observation(status,rights,policy,info["freshness"]))
                    if "location" in rights and d.get("companion"):
                        info["companion"]=d["companion"]
                response["devices"][device]=info
            if "manage" in rights:
                response["events"]=[{"at":e["at"],"operation":e["operation"],"actor":e["actor"]} for e in s["events"][-50:] if e["at"]>now-2592000]
            if "unlock" in rights or "manage" in rights:
                # Reconcile legacy requests without making a dashboard read a write.
                snapshot=dict(s, requests=deepcopy(s["requests"]))
                reconcile_time_requests(snapshot, now)
                response["requests"]={
                    k:{field:value for field,value in v.items() if field!="issuer"}
                    for k,v in snapshot["requests"].items() if v["until"]>now
                    and (v["kind"] not in SCOPED_RIGHTS or SCOPED_RIGHTS[v["kind"]].issubset(rights))
                }
            result=deepcopy(response)
            for profile in result.get("profiles",{}).values():
                profile.pop("explicitFilter",None)
                profile.setdefault("texting","approved")
                if restricted(profile):
                    profile["zones"]=[]
                    profile["school"]["zone"]=""
                    profile["zoneRestricted"]=True
            for name,child in result["children"].items():
                child.get("overrides",{}).pop("explicitFilter",None)
                base=s["profiles"][child["profile"]]
                policy=effective(s,name)
                if restricted(base) or restricted(policy):
                    if child["profile"] in result.get("profiles",{}):
                        result["profiles"][child["profile"]]["editRestricted"]=True
                    child["zoneRestricted"]=True
                    overrides=child.get("overrides",{})
                    overrides.pop("zones",None)
                    overrides.pop("school",None)
                elif missing(policy):
                    child["zoneMissing"]=True
            for device in result["devices"].values():
                if result["children"][device["child"]].get("zoneRestricted"):
                    device.pop("schoolConfigured",None)
                    (device.get("status") or {}).pop("schoolAccess",None)
            return result
        authorize(s,user,right)
        if op in ("pair","confirm"):
            child=args["child"] if op=="pair" else s["devices"][args["device"]]["child"]
            check(s["profiles"][s["children"][child]["profile"]])
            check(effective(s,child),assigning=True)
            for needed in ("contacts","location","manage"):
                authorize(s,user,needed)
        now=int(time.time())
        if "expectedRevision" in args:
            require(args["expectedRevision"]==s["revision"])
        if op in ("apk_approval","platform_approval"):
            kind=op.split("_")[0]
            change_install(s,user,args,now,kind+"Approval")
            if args.get("cancel"): op=kind+"_cancel"
        elif op=="studio":
            from . import studio
            for needed in STUDIO_RIGHTS:
                authorize(s,user,needed)
            require(type(args.get("expectedRevision")) is int)
            require(args.get("op") in ("policy","period","assign","groups"))
            # change() advances revision and approval epochs itself. Work on a copy so
            # failed group or policy validation never changes a live membership.
            candidate=deepcopy(s)
            studio.change(candidate,deepcopy(args))
            if args["op"]=="assign" and not args["rows"]:
                candidate["studio"]["assignments"].pop(args["child"],None)
            s.update(candidate)
        elif op=="text_plan":
            authorize(s,user,"contacts")
            authorize(s,user,"location")
            settings=effective(s,args["child"])
            check(settings,assigning=True)
            prior=s.get("textPlans",{}).get(args["child"])
            if prior:
                check({"zones":[r["zone"] for r in prior["rules"] if r["zone"]]})
            directory.set_rules(s,args,settings["zones"],now)
        elif op=="directory":
            directory.change(s,args)
        elif op=="family":
            s["family"]=numbers(args["numbers"])
        elif op=="permissions":
            uid=label(args["user"])
            require(uid!=user and type(args["rights"]) is list)
            require(set(args["rights"]) <= set(s["permissions"][user]))
            require(set(s["permissions"].get(uid,[])) <= set(s["permissions"][user]))
            s["permissions"][uid]=list(args["rights"])
            reconcile_time_requests(s,now)
            for device in s["devices"].values():
                for field in INSTALL_FIELDS:
                    grant=device.get(field,{})
                    rights=SCOPED_RIGHTS["install"] if "handoff" in grant else APK_RIGHTS
                    if grant.get("issuer")==uid and not rights.issubset(s["permissions"][uid]):
                        device.pop(field,None)
            self.tickets={k:v for k,v in self.tickets.items() if v[2]!=uid}
            s["devices"]={k:d for k,d in s["devices"].items() if d["confirmed"] or d.get("issuer")!=uid}
        elif op in ("profile","reset","preview"):
            name=label(args["name"])
            base={"breaks":[],"appMinutes":{},"texting":"approved",**s["profiles"][args.get("source",name)]}
            base.pop("explicitFilter",None)
            check(base)
            check(s["profiles"].get(name,{}))
            p=preset(PRESETS.index(name)) if op=="reset" else validate(merge(base,args["settings"]))
            if p["texting"]!=s["profiles"].get(name,{}).get("texting","approved"):
                authorize(s,user,"contacts")
            check(p,assigning=True)
            affected=[n for n,c in s["children"].items() if c["profile"]==name]
            for child in affected:
                check(effective(s,child))
                check(child_settings(p,s["children"][child]["overrides"]),assigning=True)
            if op=="preview": return {"affected":affected,"profile":p}
            s["profiles"][name]=p
        elif op=="child":
            name=label(args["name"])
            require(args["profile"] in s["profiles"])
            previous=s["children"].get(name,{})
            contacts=numbers(args.get("numbers",previous.get("numbers",[])))
            inherited=dict(previous.get("overrides",{}))
            inherited.pop("explicitFilter",None)
            overrides=args.get("overrides",inherited)
            require(type(overrides) is dict and "explicitFilter" not in overrides)
            if contacts!=previous.get("numbers",[]): authorize(s,user,"contacts")
            if overrides!=inherited: authorize(s,user,"profiles")
            if previous and previous["profile"]!=args["profile"]: authorize(s,user,"profiles")
            if previous:
                check(effective(s,name))
                check(s["profiles"][previous["profile"]])
            profile={"breaks":[],"appMinutes":{},"texting":"approved",**s["profiles"][args["profile"]]}
            check(profile)
            proposed=child_settings(profile,overrides)
            prior=effective(s,name)["texting"] if previous else "approved"
            if proposed["texting"]!=prior or overrides.get("texting")!=inherited.get("texting"):
                authorize(s,user,"profiles")
                authorize(s,user,"contacts")
            check(proposed,assigning=True)
            s["children"][name]={"profile":args["profile"],"numbers":contacts,"overrides":overrides}
        elif op=="pair":
            require(args["child"] in s["children"])
            hosts=list(dict.fromkeys(endpoint(h) for h in args["hosts"] if h))
            require(1<=len(hosts)<=2)
            self.tickets={k:v for k,v in self.tickets.items() if v[1]>now and v[0]!=args["child"]}
            code=secrets.token_urlsafe(32)
            self.tickets[digest(code)]=(args["child"],now+180,user)
            return {"hosts":hosts,"ticket":code}
        elif op=="companion":
            authorize(s,user,"location")
            device=s["devices"][args["device"]]
            require(device["confirmed"])
            tracker=args["tracker"]
            require(isinstance(tracker,str) and (not tracker or re.fullmatch(r"device_tracker\.[a-z0-9_]+",tracker)))
            require(not tracker or not any(d is not device and d.get("companion")==tracker for d in s["devices"].values()))
            device["companion"]=tracker
        elif op=="confirm":
            d=s["devices"][args["device"]]
            require(not d["confirmed"] and d["expires"]>now)
            proof=args["confirmation"]
            require(isinstance(proof,str) and len(proof)<=32 and "challenge" in d)
            if not secrets.compare_digest(d["challenge"],digest(proof.strip().lower())):
                d["attempts"]+=1
                if d["attempts"]>=3: del s["devices"][args["device"]]
                return {"ok":False,"remaining":max(0,3-d["attempts"])}
            for field in ("challenge","attempts","issuer","expires"): del d[field]
            d["confirmed"]=True
        elif op=="revoke":
            child=s["devices"][args["device"]]["child"]
            if s.get("rewardRules",{}).get(child,{}).get("device")==args["device"]:
                del s["rewardRules"][child]
            del s["devices"][args["device"]]
            s["requests"]={k:v for k,v in s["requests"].items() if v["device"]!=args["device"]}
        elif op=="withdraw_unlock":
            current=parent_requests(s,now).get(args["id"])
            require(current and current["state"]=="approved" and
                    all(args[key]==current[key] for key in ("device","child","until","minutes")))
            # Keep the ID terminal until expiry. A second phone check must not
            # turn the same request into a new approval opportunity.
            req=s["requests"][args["id"]]
            req.update(state="expired",minutes=0)
            req.pop("issuer",None)
        elif op=="decision":
            req=s["requests"][args["id"]]
            if req["kind"]!="unlock": authorize(s,user,"manage")
            for needed in SCOPED_RIGHTS.get(req["kind"], ()):
                authorize(s,user,needed)
            require(req["until"]>now and req["state"]=="pending")
            minutes=args.get("minutes",req["minutes"])
            require(type(minutes) is int and 1<=minutes<=1440 and type(args["approve"]) is bool)
            if req["kind"]=="unlock":
                current=parent_requests(s,now).get(args["id"])
                require(current and all(args[key]==current[key] for key in ("device","child","until") if key in args))
                if args["approve"]:
                    require(minutes<=current["minutes"])
            if req["kind"] in TIMED_REQUESTS:
                reconcile_time_requests(s,now)
                require(args["id"] in s["requests"] and req["until"]>now)
                d=s["devices"][req["device"]]
                rule=effective(s,d["child"])["requests"][req["kind"]]
                require(d["confirmed"] and rule["enabled"])
                if args["approve"]:
                    if req["kind"]=="install":
                        policy=effective(s,d["child"])
                        require(missing_for_install(d,policy,req["package"],now))
                    require(minutes<=req["minutes"])
                    req.update(approvedAt=now,until=now+60*minutes)
                else:
                    minutes=0
                    req["until"]=now+60*rule["cooldown"]
            if args["approve"]: req["issuer"]=user
            req.update(state="approved" if args["approve"] else "denied",minutes=minutes)
        else:
            raise ValueError("Unsupported operation")
        if op in ("child","family","profile","reset","directory","text_plan","studio"):
            directory.prune(s)
            # Only add new wire fields with a revision change. A phone can reject
            # a different policy body at its already cached revision.
            for profile in s["profiles"].values():
                profile.setdefault("breaks",[])
                profile.setdefault("appMinutes",{})
                profile.setdefault("texting","approved")
                profile.pop("explicitFilter",None)
            for child in s["children"].values():
                child["overrides"].pop("explicitFilter",None)
            if op!="studio":
                refresh_approval_periods(s)
                s["revision"]+=1
            reconcile_time_requests(s,now)
            for device in s["devices"].values():
                for field in INSTALL_FIELDS:
                    device.pop(field,None)
        s["events"]=[e for e in s["events"] if e["at"]>now-2592000][-499:]
        s["events"].append({"at":now,"actor":user,"operation":op})
        return {"ok":True}

    def phone(self,device,key,body,*,parent_group=True,report_at=None):
        s=self.state
        now=int(time.time())
        require(re.fullmatch("[a-f0-9]{32}",device) and re.fullmatch("[a-f0-9]{64}",key))
        require(isinstance(body,dict))
        if "restoreHold" in s or device in s.get("restorePending", {}):
            from .restore import phone
            return phone(s, device, key, body)
        require("restoreCode" not in body)
        if "platformClaim" in body or "apkClaim" in body:
            kind="platformClaim" if "platformClaim" in body else "apkClaim"
            require(set(body)<={kind,"status"})
            require(type(body[kind]) is str and re.fullmatch("[a-f0-9]{32}", body[kind]))
            if kind=="platformClaim":
                status=body.get("status")
                require(type(status) is dict and type(status.get("revision")) is int
                        and status["revision"]==s["revision"]
                        and all(type(status.get(k)) is int and 0<status[k]<=2_100_000_000
                                for k in ("agent","launcher")))
        if "renewConfirmation" in body:
            require(body["renewConfirmation"] is True and set(body)<= {"renewConfirmation","status"})
        if "ticket" in body:
            require(device not in s["devices"])
            child,expiry,issuer=self.tickets.pop(digest(body["ticket"]))
            require(expiry>now)
            confirmation=f"{secrets.randbelow(100_000_000):08d}"
            s["devices"][device]={"child":child,"keyHash":digest(key),"confirmed":False,"expires":expiry,
                                  "issuer":issuer,"attempts":0,"challenge":digest(confirmation)}
            return {"pending":True,"confirmation":confirmation}
        d=s["devices"][device]
        require(secrets.compare_digest(digest(key),d["keyHash"]))
        if not d["confirmed"]:
            require(d["expires"]>now)
            if "renewConfirmation" in body:
                require("challenge" in d and d["attempts"]<3)
                # Keep the original enrollment deadline, attempt counter and issuer.
                confirmation=f"{secrets.randbelow(100_000_000):08d}"
                d["challenge"]=digest(confirmation)
                return {"pending":True,"confirmation":confirmation}
            return {"pending":True}
        # Use the same server receipt time for settings and app reports.
        d["last"]=now if report_at is None else report_at
        status=body.get("status",{})
        require(type(status) is dict)
        reported=reported_settings(status)
        if d.get("rollbackDetected") or reported.get("revision",0)>s["revision"]:
            # Never auto-resume by editing the server until its revision catches up.
            # One authenticated phone cannot place the rest of the household on hold.
            if not d.get("rollbackDetected"):
                d.update(rollbackDetected=True,status={"revision":reported["revision"]})
                s["requests"]={k:v for k,v in s["requests"].items() if v["device"]!=device}
                for field in INSTALL_FIELDS:
                    d.pop(field,None)
            return {"restoreHold":True}
        d["status"]=reported
        if "installedApps" in body and isinstance(body["installedApps"], dict):
            d["installedApps"]=clean_installed_apps(body["installedApps"])
        if "parentAppRule" in body:
            require(reported.get("parent") is True and reported.get("revision")==s["revision"])
            rule=body["parentAppRule"]
            require(isinstance(rule, dict) and set(rule)=={"package", "mode"})
            pkg, mode = rule["package"], rule["mode"]
            require(valid_app_package(pkg) and pkg not in APP_STORES
                    and pkg != "app.familyphone" and not pkg.startswith("org.kidsphone.")
                    and mode in ("allow", "remove", "block", "ask", "hide"))
            child = s["children"][d["child"]]
            apps = dict(effective(s, d["child"])["apps"])
            if mode == "remove":
                apps.pop(pkg, None)
            else:
                apps[pkg] = mode
            overrides = {**child["overrides"], "apps": apps}
            actor = next((u for u, r in s["permissions"].items()
                          if "manage" in r and "profiles" in r), None)
            require(actor is not None)
            self.admin(actor, "child", dict(name=d["child"], profile=child["profile"], overrides=overrides))
        if (reported.get("revision")==s["revision"] and reported.get("sms") is True
                and type(status.get("smsLine")) is bool):
            reported["smsLine"]=status["smsLine"]
        if reported.get("revision")==s["revision"] and (mode:=agent_texting(status)):
            reported["agentTexting"]=mode
        reward=status.get("activeReward")
        if isinstance(reward,str) and re.fullmatch("[0-9a-f]{32}",reward):
            d["rewardReceipt"]=reward
        else:
            d.pop("rewardReceipt",None)
        receipt=status.get("activePause")
        if isinstance(receipt,str) and re.fullmatch("[0-9a-f]{32}",receipt):
            d["pauseReceipt"]=receipt
        else:
            d.pop("pauseReceipt",None)
        if type(status.get("schoolAccess")) is bool and d["status"].get("owner") is True:
            d["status"]["schoolAccess"]=status["schoolAccess"]
        if "platformClaim" not in body and isinstance(d.get("lastPlatformClaim"),dict):
            d["lastPlatformClaim"]["reported"]=True
        # Android compares JSON byte order at equal revisions. Preserve the
        # original legacy shape only on the wire until the next policy edit.
        p=effective(s,d["child"],legacy_wire=True)
        # A legacy sender could turn receive-only into two-way access. Never
        # give it a recipient list. Capability changes affect this phone only.
        if p.get("texting")=="receive" and reported.get("textingModes") is not True:
            p["numbers"]=[]
            p["approvalPeriods"]={}
        if d["child"] in s.get("textPlans",{}):
            directory.restrict(s,d["child"],p)
        if observed:=app_report(status,p):
            d["status"]["apps"]=observed
        out={"policy":p}
        if "studio" in s:
            from . import studio
            plan=studio.compile_child(s,d["child"],parent_group=parent_group)
            out["studio"]=plan
            studio.accept_status(plan,d,body.get("studioStatus"),s["revision"],d["last"])
        if body.get("addressBook") is True:
            out["addressBook"]=directory.sync(s,d,body,out)
        s["requests"]={k:v for k,v in s["requests"].items() if v["until"]>now}
        reconcile_time_requests(s,now)
        for field in INSTALL_FIELDS:
            if grant:=current_install(s,d,p,now,field):
                out[field]=grant
        for kind in TIMED_REQUESTS:
            timed_response(s,device,body,p,now,out,kind)
        if "request" in body and body.get("kind") not in TIMED_REQUESTS:
            rid=body["request"]
            kind=body["kind"]
            require(re.fullmatch("[a-f0-9]{32}",rid))
            require(kind=="unlock")
            if rid not in s["requests"]:
                require(not any(r["device"]==device and r["kind"]==kind and r["state"]=="pending" for r in s["requests"].values()))
                s["requests"][rid]={"device":device,"kind":kind,"until":now+120,"state":"pending","minutes":p["onlineMinutes"]}
            req=s["requests"][rid]
            require(req["device"]==device and req["kind"]==kind)
            out["decision"]=dict(req,id=rid)
            out["decision"].pop("issuer",None)
        return out
