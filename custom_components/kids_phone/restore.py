"""Fail-closed startup and reauthorization for an explicitly isolated backup restore."""
from copy import deepcopy
from pathlib import Path
import re
import secrets
import time

from .policy import RIGHTS, digest, effective, initial, reconcile_time_requests, refresh_approval_periods, require

# Keep room for later edits and stay exactly representable in the web panel.
MAX_REVISION = (1 << 52) - 1


async def marked(hass):
    path = Path(hass.config.path("kids_phone_restore"))

    def present():
        try:
            path.lstat()
        except FileNotFoundError:
            return False
        return True

    return await hass.async_add_executor_job(present)


def retire_filter(state):
    for profile in state["profiles"].values():
        profile.pop("explicitFilter", None)
    for child in state["children"].values():
        child.get("overrides", {}).pop("explicitFilter", None)


def quarantine(previous):
    """Import configuration only. Never interpret a restored approval as current."""
    require(previous and type(previous["revision"]) is int and 0 < previous["revision"] < MAX_REVISION)
    state = initial("")
    state["permissions"] = {}
    state.pop("ownerGrant", None)
    for field in ("revision", "profiles", "children", "family"):
        state[field] = deepcopy(previous[field])
    if "textPlans" in previous:
        state["textPlans"] = {child: {"rules": deepcopy(plan["rules"])}
                              for child, plan in previous["textPlans"].items()}
    if "directory" in previous:
        state["directory"] = deepcopy(previous["directory"])
    for profile in state["profiles"].values():
        profile.setdefault("breaks", [])
        profile.setdefault("appMinutes", {})
        profile.setdefault("texting", "approved")
    retire_filter(state)
    waiting = {}
    for device, record in {**previous.get("restorePending", {}), **previous["devices"]}.items():
        if not record.get("confirmed"):
            continue
        require(record["child"] in state["children"])
        waiting[device] = dict(child=record["child"], keyHash=record["keyHash"], confirmed=True)
    state.update(restoreHold=secrets.token_hex(16), restorePending=waiting)
    return state


def audit(state, user, operation):
    now = int(time.time())
    state["events"] = [e for e in state["events"] if e["at"] > now-2592000][-499:]
    state["events"].append(dict(at=now, actor=user.id, operation=operation))


def owner(user):
    if not user or user.is_owner is not True or not user.is_active or user.system_generated:
        raise PermissionError


async def held(state, user, op, args, hass):
    owner(user)
    session = state["restoreHold"]
    if op == "access" and not args:
        return {"accessStamp": digest(session)}
    if op == "read" and not args:
        review = {key: deepcopy(state[key]) for key in ("profiles", "children", "family", "revision")}
        retire_filter(review)
        review.update(session=session, marker=await marked(hass), phones=len(state["restorePending"]))
        return {"restoreHold": review, "accessStamp": digest(session)}
    if op != "restore_resume":
        raise PermissionError
    require(set(args) == {"session", "expectedRevision", "confirm"} and args["confirm"] is True
            and args["session"] == session and type(args["expectedRevision"]) is int
            and args["expectedRevision"] == state["revision"] and not await marked(hass))
    # A rolled-back messaging epoch could expose texts from an intervening period.
    retire_filter(state)
    refresh_approval_periods(state)
    state["revision"] += 1
    state["permissions"] = {user.id: list(RIGHTS)}
    state["ownerGrant"] = user.id
    del state["restoreHold"]
    audit(state, user, "restore_resume")
    return {"ok": True}


def expire(record, now, revision):
    # Persist observed expiry even if the clock later rolls back. An early clock
    # must not reset an existing attempt lock or issue another code.
    if now >= record.get("expires", 0):
        for key in ("issued", "expires", "challenge", "reviewedRevision", "attempts"):
            record.pop(key, None)
    elif now < record["issued"] or record.get("reviewedRevision") != revision:
        record.pop("challenge", None)



def waiting(state):
    now = int(time.time())
    result = {}
    for device, record in state["restorePending"].items():
        expire(record, now, state["revision"])
        attempts = record.get("attempts", 0)
        deadline = record["expires"] if "challenge" in record or attempts >= 3 else 0
        result[device] = dict(child=record["child"], revision=record.get("revision", 0),
                              expires=deadline, attempts=attempts)
    return result


def phone(state, device, key, body):
    record = state["restorePending"][device]
    require(secrets.compare_digest(record["keyHash"], digest(key)))
    reply = {"restoreHold": True}
    now = int(time.time())
    expire(record, now, state["revision"])
    if "restoreHold" in state or "restoreCode" not in body:
        return reply
    require(set(body) == {"restoreCode", "status"} and body["restoreCode"] is True)
    rev = body["status"]["revision"]
    require(type(rev) is int and 0 < rev < MAX_REVISION)
    if now < record.get("issued", 0):
        return reply
    if "issued" not in record:
        record.update(issued=now, expires=now+180, attempts=0)
    require(record["attempts"] < 3)
    code = secrets.token_hex(4)
    record.update(challenge=digest(code), revision=rev, reviewedRevision=state["revision"])
    return dict(reply, confirmation=code)


def review(state, user, op, args, hass):
    from homeassistant.auth.permissions.const import POLICY_READ

    owner(user)
    if not set(RIGHTS).issubset(state["permissions"].get(user.id, ())):
        raise PermissionError
    require(type(args["expectedRevision"]) is int and args["expectedRevision"] == state["revision"])
    if op == "restore_discard":
        require(set(args) == {"device", "confirm", "expectedRevision"} and args["confirm"] is True)
        del state["restorePending"][args["device"]]
        audit(state, user, op)
        return {"ok": True}
    require(op == "restore_confirm" and set(args) == {"device", "code", "expectedRevision"})
    device, code = args["device"], args["code"]
    record = state["restorePending"][device]
    now = int(time.time())
    expire(record, now, state["revision"])
    if "challenge" not in record:
        return {"ok": False}
    require(record["attempts"] < 3 and device not in state["devices"])
    require(type(code) is str and re.fullmatch("[0-9a-fA-F]{8}", code))
    if not secrets.compare_digest(record["challenge"], digest(code.lower())):
        record["attempts"] += 1
        return {"ok": False, "remaining": 3-record["attempts"]}
    child = record["child"]
    policy = effective(state, child)
    base = state["profiles"][state["children"][child]["profile"]]
    zones = set(policy["zones"]) | set(base["zones"])
    if not all(user.permissions.check_entity(z.lower(), POLICY_READ) for z in zones):
        raise PermissionError
    require(set(policy["zones"]).issubset(hass.states.async_entity_ids("zone")))
    if record["revision"] >= state["revision"]:
        state["revision"] = record["revision"] + 1
        reconcile_time_requests(state, now)
        for phone_record in state["devices"].values():
            phone_record.pop("apkApproval", None)
            phone_record.pop("platformApproval", None)
    state["devices"][device] = dict(child=child, confirmed=True, keyHash=record["keyHash"])
    del state["restorePending"][device]
    audit(state, user, "restore_confirm")
    return {"ok": True}
