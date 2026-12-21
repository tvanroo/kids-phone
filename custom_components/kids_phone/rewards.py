"""One preapproved reward for one phone. All operations use the household transaction."""
import secrets
import time

from . import pauses
from .policy import effective, reconcile_time_requests, require

RIGHTS = pauses.RIGHTS | {"unlock"}


def authorized(state, child, user):
    return pauses.authorized(state, child, user) and RIGHTS.issubset(state["permissions"][user.id])


def limit(state, child):
    setting = effective(state, child)["requests"]["time"]
    return min(60, setting["minutes"]) if setting["enabled"] else 0


def capable(state, child, device):
    record = state["devices"].get(device, {})
    status = record.get("status") or {}
    return (record.get("confirmed") and record["child"] == child
            and status.get("timeReward") is True and status.get("revision") == state["revision"])


async def current(state, child, rule, auth):
    if not rule or rule.get("stale"):
        return False
    if (rule["revision"] != state["revision"] or rule["minutes"] > limit(state, child)
            or not capable(state, child, rule["device"])
            or not authorized(state, child, await auth.async_get_user(rule["issuer"]))):
        rule["stale"] = True
        return False
    return True


def deadline(rule, now):
    if not rule or rule.get("stale") or rule.get("expired"):
        return 0
    start = rule.get("start")
    end = start + rule["minutes"] * 60 if start else rule["expires"]
    if not (start or rule["created"]) <= now < end:
        rule["expired"] = True
        return 0
    return end if start else 0


async def configure(state, user, op, args, auth):
    child = args["child"]
    if not authorized(state, child, user):
        raise PermissionError
    rules = state.setdefault("rewardRules", {})
    previous = rules.get(child)
    require(args["expectedId"] == (previous["id"] if previous else ""))
    valid = await current(state, child, previous, auth)
    now = int(time.time())
    until = deadline(previous, now)
    if op == "reward_cancel":
        require(previous and set(args) == {"child", "expectedId", "until"}
                and type(args["until"]) is int and args["until"] == until)
        del rules[child]
    else:
        require(op == "reward_arm" and set(args) == {
            "child", "expectedRevision", "expectedId", "minutes", "device"})
        require(type(args["expectedRevision"]) is int and args["expectedRevision"] == state["revision"])
        require(not valid or previous.get("expired"))
        require(state.get("nextReward", {}).get(child, 0) <= now)
        require(type(args["minutes"]) is int and 1 <= args["minutes"] <= limit(state, child))
        require(capable(state, child, args["device"]))
        rules[child] = dict(id=secrets.token_hex(16), device=args["device"], issuer=user.id,
                            revision=state["revision"], minutes=args["minutes"], created=now,
                            expires=now + 86400)
    pauses.audit(state, user.id, op, now)
    return {"ok": True}


async def activate(state, rule_id, actor, auth):
    if not state or type(rule_id) is not str or not pauses.IDENTIFIER.fullmatch(rule_id):
        raise PermissionError
    for child, rule in state.get("rewardRules", {}).items():
        if rule["id"] != rule_id:
            continue
        if actor is not None and not authorized(state, child, await auth.async_get_user(actor)):
            raise PermissionError
        # Commit observed invalidation before reporting a failed service call.
        if not await current(state, child, rule, auth):
            return False
        now = int(time.time())
        deadline(rule, now)
        if rule.get("start"):
            return True
        if rule.get("expired"):
            return False
        reconcile_time_requests(state, now)
        require(not any(req["kind"] == "time" and state["devices"][req["device"]]["child"] == child
                        for req in state["requests"].values()))
        cooldown = state.setdefault("nextReward", {})
        require(cooldown.get(child, 0) <= now)
        cooldown[child] = now + 86400
        rule.update(start=now, activation=secrets.token_hex(16))
        pauses.audit(state, actor or "automation", "reward_start", now)
        return True
    raise PermissionError


async def deliver(state, device, reply, auth):
    if "policy" not in reply:
        return
    child = state["devices"][device]["child"]
    rule = state.get("rewardRules", {}).get(child)
    if not rule or device != rule["device"] or not rule.get("start"):
        return
    if await current(state, child, rule, auth) and (until := deadline(rule, int(time.time()))):
        reply["timeReward"] = dict(id=rule["activation"], revision=rule["revision"],
                                   minutes=rule["minutes"], until=until)


async def project(state, data, auth):
    if not RIGHTS.issubset(data.get("rights", ())):
        return
    for name, child in data["children"].items():
        if child.get("zoneRestricted"):
            continue
        rule = state.get("rewardRules", {}).get(name, {})
        valid = await current(state, name, rule, auth)
        maximum = limit(state, name)
        until = deadline(rule, int(time.time()))
        child["rewardRule"] = dict(id=rule.get("id", ""), device=rule.get("device", ""),
            minutes=rule.get("minutes", min(15, maximum)), maxMinutes=maximum,
            stale=bool(rule and not valid), expires=0 if rule.get("expired") else rule.get("expires", 0),
            until=until, next=state.get("nextReward", {}).get(name, 0))
        for key, phone in data["devices"].items():
            if phone["child"] != name or not phone["confirmed"]:
                continue
            observed = state["devices"][key].get("rewardReceipt")
            if not capable(state, name, key):
                result = "unsupported"
            elif until and rule["device"] == key:
                result = "reported" if observed == rule["activation"] and phone["freshness"] == "recent" else "pending"
            else:
                result = "clearing" if observed else "idle"
            phone["rewardStatus"] = result
