"""One parent-authorized, restrictive automation per child. All mutations run under the household lock."""
import re
import secrets
import time

from .policy import effective, eligible_package, require

RIGHTS = frozenset({"manage", "profiles", "devices"})
IDENTIFIER = re.compile("[0-9a-f]{32}")


def permitted(state, uid):
    return RIGHTS.issubset(state["permissions"].get(uid, ()))


def audit(state, actor, operation, now):
    events = [item for item in state["events"] if item["at"] > now - 2592000][-499:]
    state["events"] = events + [dict(at=now, actor=actor, operation=operation)]


def eligible(state, child, package):
    policy = effective(state, child)
    return package == "*" or (eligible_package(policy, package)
                              and policy["apps"].get(package) in ("allow", "ask"))


def authorized(state, child, user):
    from homeassistant.auth.permissions.const import POLICY_READ
    if not user or not user.is_active or user.system_generated or not permitted(state, user.id):
        return False
    base = state["profiles"][state["children"][child]["profile"]]
    zones = set(base["zones"]) | set(effective(state, child)["zones"])
    return not zones or ("location" in state["permissions"][user.id] and
                         all(user.permissions.check_entity(z.lower(), POLICY_READ) for z in zones))


async def current(state, child, rule, auth):
    if (not rule or rule.get("revision") != state["revision"]
            or not permitted(state, rule["issuer"])
            or not eligible(state, child, rule["package"])):
        return False
    user = await auth.async_get_user(rule["issuer"])
    return authorized(state, child, user)


def expires(rule, now):
    start = rule.get("start", 0)
    end = start + rule["minutes"] * 60
    if start and not start <= now < end:
        rule.pop("start")
        rule.pop("activation", None)
        rule["expired"] = True
        return 0
    return end if start else 0


def configure(state, uid, op, args):
    if not permitted(state, uid):
        raise PermissionError
    child = args["child"]
    require(child in state["children"])
    rules = state.setdefault("pauseRules", {})
    previous = rules.get(child, {})
    require(args["expectedId"] == previous.get("id", ""))
    now = int(time.time())
    if op == "pause_stop":
        require(set(args) == {"child", "expectedId", "until"} and previous
                and type(args["until"]) is int and args["until"] > now
                and expires(previous, now) == args["until"])
        previous.pop("start")
        previous.pop("activation")
    else:
        require(op == "pause_rule" and set(args) == {
            "child", "expectedRevision", "expectedId", "minutes", "package", "expectedUntil"})
        require(type(args["expectedUntil"]) is int and args["expectedUntil"] ==
                (expires(previous, now) if previous else 0))
        require(type(args["expectedRevision"]) is int and args["expectedRevision"] == state["revision"])
        package, minutes = args["package"], args["minutes"]
        require(type(package) is str and type(minutes) is int)
        if package:
            require(1 <= minutes <= 60 and eligible(state, child, package))
            rules[child] = dict(id=secrets.token_hex(16), issuer=uid, package=package,
                                minutes=minutes, revision=state["revision"])
        else:
            require(minutes == 0 and previous)
            del rules[child]
            op = "pause_disable"
    audit(state, uid, op, now)
    return {"ok": True}


async def activate(state, rule_id, actor, auth):
    if not state or type(rule_id) is not str or not IDENTIFIER.fullmatch(rule_id):
        raise PermissionError
    if actor is not None:
        user = await auth.async_get_user(actor)
        if not permitted(state, actor) or not user or not user.is_active or user.system_generated:
            raise PermissionError
    for child, rule in state.get("pauseRules", {}).items():
        if rule["id"] != rule_id:
            continue
        if actor is not None and not authorized(state, child, user):
            raise PermissionError
        if not await current(state, child, rule, auth):
            raise PermissionError
        now = int(time.time())
        deadlines = state.setdefault("nextPause", {})
        if deadlines.get(child, 0) > now:
            # A retry cannot extend or restart a pause, even after manual cancellation.
            return {"ok": True}
        deadlines[child] = now + 86400
        rule.pop("expired", None)
        rule.update(start=now, activation=secrets.token_hex(16))
        audit(state, actor or "automation", "pause_start", now)
        return {"ok": True}
    raise PermissionError


async def project(state, data, auth):
    if not RIGHTS.issubset(data.get("rights", ())):
        return
    valid = {}
    for name, child in data["children"].items():
        if data["children"][name].get("zoneRestricted"):
            continue
        rule = state.get("pauseRules", {}).get(name)
        enabled = await current(state, name, rule, auth)
        if rule and not enabled:
            rule.pop("start", None)
            rule.pop("activation", None)
        until = expires(rule, int(time.time())) if enabled else 0
        if until:
            valid[name] = rule["activation"]
        child["pauseRule"] = dict(id=rule["id"] if rule else "", package=rule["package"] if rule else "*",
                                  minutes=rule["minutes"] if rule else 15, stale=bool(rule and not enabled),
                                  until=until, next=state.get("nextPause", {}).get(name, 0))
    for key, device in data["devices"].items():
        if not device["confirmed"]:
            continue
        name = device["child"]
        if data["children"][name].get("zoneRestricted"):
            continue
        rule = state.get("pauseRules", {}).get(name)
        observed = state["devices"][key].get("pauseReceipt")
        if not rule and not observed:
            continue
        status = device.get("status") or {}
        if status.get("appPause") is not True:
            result = "unsupported"
        elif name in valid:
            result = "reported" if (observed == valid[name] and status.get("revision") == state["revision"]
                                    and device["freshness"] == "recent") else "pending"
        elif observed:
            result = "clearing"
        else:
            result = "expired" if rule and rule.get("expired") else "idle"
        device["pauseStatus"] = result


async def deliver(state, device, reply, auth):
    if "policy" not in reply:
        return
    record = state["devices"][device]
    child = record["child"]
    rule = state.get("pauseRules", {}).get(child)
    if not rule or not rule.get("start"):
        return
    if not await current(state, child, rule, auth):
        rule.pop("start", None)
        rule.pop("activation", None)
        return
    until = expires(rule, int(time.time()))
    if until and record["status"].get("appPause") is True:
        reply["appPause"] = dict(id=rule["activation"], package=rule["package"], minutes=rule["minutes"],
                                 until=until, revision=rule["revision"])
