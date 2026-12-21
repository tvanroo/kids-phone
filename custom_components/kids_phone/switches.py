"""Revision-bound profile transitions. Called inside the household transaction."""
import secrets
import time

from homeassistant.auth.permissions.const import POLICY_READ

from .pauses import IDENTIFIER, audit
from .policy import RIGHTS, INSTALL_FIELDS, child_settings, require


def permitted(state, user):
    return (user and user.is_active and not user.system_generated
            and set(RIGHTS).issubset(state["permissions"].get(user.id, ())))


def visible(state, child, target, user):
    if not permitted(state, user):
        return False
    record = state["children"][child]
    zones = (set(state["profiles"][record["profile"]]["zones"])
             | set(state["profiles"][target]["zones"])
             | set(record["overrides"].get("zones", ())))
    return all(user.permissions.check_entity(z.lower(), POLICY_READ) for z in zones)


def compare(state, child, target, user, hass):
    record = state["children"][child]
    require(target != record["profile"])
    if not visible(state, child, target, user):
        raise PermissionError
    def settings(name):
        base = {"breaks": [], "appMinutes": {}, **state["profiles"][name]}
        return child_settings(base, record["overrides"])
    before, after = settings(record["profile"]), settings(target)
    require(set(after["zones"]).issubset(hass.states.async_entity_ids("zone")))
    # Unknown fields and mixed changes always require the review path.
    changes = [dict(field=key, before=before.get(key), after=after.get(key))
               for key in sorted(before.keys() | after.keys()) if before.get(key) != after.get(key)]
    automatic = all(
        (item["field"] in ("weekday", "weekend", "end") and item["after"] < item["before"]) or
        (item["field"] in ("weekdayStart", "weekendStart") and item["after"] > item["before"])
        for item in changes)
    # The revision is household-wide. Changing it can cancel another child's pause,
    # grant or installation, even if this child's effective settings only tighten.
    revision = state["revision"]
    if (state["requests"]
            or any(field in d for d in state["devices"].values() for field in INSTALL_FIELDS)
            or any(r["revision"] == revision for key in ("pauseRules", "rewardRules")
                   for r in state.get(key, {}).values())
            or any(name != child and r["revision"] == revision and r["state"] in ("armed", "pending")
                   for name, r in state.get("switchRules", {}).items())):
        automatic = False
    return dict(changes=changes, automatic=automatic)


async def refresh(state, child, rule, hass):
    if not rule or rule["state"] in ("expired", "stale"):
        return
    if rule["revision"] != state["revision"]:
        rule["state"] = "stale"
    elif rule["state"] == "applied":
        return
    else:
        issuer = await hass.auth.async_get_user(rule["issuer"])
        if not visible(state, child, rule["target"], issuer):
            rule["state"] = "stale"
        else:
            now = int(time.time())
            if not rule["start"] <= now < rule["expires"]:
                rule["state"] = "expired"
            elif not set(state["children"][child]["overrides"].get(
                    "zones", state["profiles"][rule["target"]]["zones"])).issubset(
                        hass.states.async_entity_ids("zone")):
                rule["state"] = "stale"
    if rule["state"] in ("expired", "stale"):
        rule.pop("reviewId", None)


def apply(home, child, rule, user, hass):
    state = home.state
    home.admin(user.id, "child", dict(name=child, profile=rule["target"], expectedRevision=rule["revision"]),
               can_read_zone=lambda zone: user.permissions.check_entity(zone.lower(), POLICY_READ),
               zone_exists=lambda zone: zone in hass.states.async_entity_ids("zone"))
    rule.update(state="applied", revision=state["revision"], expires=0)
    rule.pop("reviewId", None)
    audit(state, user.id, "switch_apply", int(time.time()))


async def manage(home, user, op, args, hass):
    state = home.state
    if not permitted(state, user):
        raise PermissionError
    child = args["child"]
    require(child in state["children"] and type(args["expectedRevision"]) is int
            and args["expectedRevision"] == state["revision"])
    if op == "switch_preview":
        require(set(args) == {"child", "expectedRevision", "target"})
        return compare(state, child, args["target"], user, hass)
    rules = state.setdefault("switchRules", {})
    rule = rules.get(child)
    require(args["expectedId"] == (rule["id"] if rule else ""))
    await refresh(state, child, rule, hass)
    now = int(time.time())
    if op == "switch_arm":
        require(set(args) == {"child", "expectedRevision", "target", "expectedId", "expectedAutomatic"})
        require(type(args["expectedAutomatic"]) is bool)
        require(not rule or rule["state"] in ("expired", "stale", "applied"))
        target = args["target"]
        preview = compare(state, child, target, user, hass)
        rules[child] = dict(id=secrets.token_hex(16), issuer=user.id, revision=state["revision"],
                            target=target, start=now, expires=now+86400, state="armed",
                            automatic=args["expectedAutomatic"] and preview["automatic"])
    else:
        require(set(args) == {"child", "expectedId", "reviewId", "expectedRevision"})
        if rule and rule["state"] in ("expired", "stale"):
            # Persist observed expiry even when a stale panel submits its old review ID.
            return {"ok": False}
        require(rule and rule.get("reviewId", "") == args["reviewId"])
        if not visible(state, child, rule["target"], user):
            raise PermissionError
        if op == "switch_cancel":
            require(rule["state"] in ("armed", "pending"))
            del rules[child]
        else:
            require(op == "switch_approve")
            if rule["state"] != "pending":
                return {"ok": False}
            compare(state, child, rule["target"], user, hass)
            apply(home, child, rule, user, hass)
    audit(state, user.id, op, now)
    return {"ok": True}


async def activate(home, rule_id, actor, hass):
    state = home.state
    if not state or type(rule_id) is not str or not IDENTIFIER.fullmatch(rule_id):
        raise PermissionError
    for child, rule in state.get("switchRules", {}).items():
        if rule["id"] != rule_id:
            continue
        await refresh(state, child, rule, hass)
        if rule["state"] in ("expired", "stale"):
            return False
        if actor is not None and not visible(state, child, rule["target"], await hass.auth.async_get_user(actor)):
            raise PermissionError
        if rule["state"] in ("applied", "pending"):
            return True
        require(rule["state"] == "armed")
        issuer = await hass.auth.async_get_user(rule["issuer"])
        preview = compare(state, child, rule["target"], issuer, hass)
        now = int(time.time())
        if not rule["start"] <= now < rule["expires"]:
            rule["state"] = "expired"
            return False
        if rule["automatic"] and preview["automatic"]:
            apply(home, child, rule, issuer, hass)
        else:
            rule.update(state="pending", reviewId=secrets.token_hex(16), start=now,
                        expires=now+900, automatic=False)
        audit(state, actor or "automation", "switch_trigger", now)
        return True
    raise PermissionError


async def project(state, data, user, hass):
    if not permitted(state, user):
        return
    for child, record in data["children"].items():
        if record.get("zoneRestricted"):
            continue
        rule = state.get("switchRules", {}).get(child, {})
        await refresh(state, child, rule, hass)
        targets = []
        for target in state["profiles"]:
            if target == record["profile"] or not visible(state, child, target, user):
                continue
            try:
                settings = child_settings({"breaks": [], "appMinutes": {}, **state["profiles"][target]},
                                          state["children"][child]["overrides"])
            except (ValueError, TypeError, KeyError):
                continue
            if set(settings["zones"]).issubset(hass.states.async_entity_ids("zone")):
                targets.append(target)
        if rule and not visible(state, child, rule["target"], user):
            continue
        info = dict(id=rule.get("id", ""), target=rule.get("target", ""), state=rule.get("state", "off"),
                    expires=rule.get("expires", 0), reviewId=rule.get("reviewId", ""), changes=[],
                    revision=state["revision"], automatic=False, targets=targets)
        if info["state"] in ("armed", "pending"):
            info.update(compare(state, child, rule["target"], user, hass))
            # Once shown as requiring review, never silently upgrade to automatic.
            rule["automatic"] = info["automatic"] = rule["automatic"] and info["automatic"]
        if info["state"] == "applied":
            for device in data["devices"].values():
                if device["child"] == child and device["confirmed"]:
                    reported = (device.get("status") or {}).get("revision") == rule["revision"]
                    device["switchStatus"] = "reported" if reported and device["freshness"] == "recent" else "pending"
        record["switchRule"] = info
