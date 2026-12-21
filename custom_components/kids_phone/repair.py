"""Owner-approved replacement of one enrolled phone's unavailable credential."""
import re
import secrets
import time

from .policy import RIGHTS, INSTALL_FIELDS, digest, effective, require
from .restore import audit


def eligible(state, record, user, hass):
    from homeassistant.auth.permissions.const import POLICY_READ
    if (not user or user.is_owner is not True or not user.is_active or user.system_generated
            or not set(RIGHTS).issubset(state["permissions"].get(user.id, ()))
            or not record.get("confirmed") or record.get("rollbackDetected") or "restoreHold" in state):
        return False
    child = record["child"]
    base = state["profiles"][state["children"][child]["profile"]]
    zones = set(effective(state, child)["zones"])
    return (zones.issubset(hass.states.async_entity_ids("zone"))
            and all(user.permissions.check_entity(z.lower(), POLICY_READ)
                    for z in zones | set(base["zones"])))


def current(state, record, now):
    pending = record.get("repair")
    if pending and (pending["revision"] != state["revision"] or record.get("rollbackDetected")
                    or not pending["issued"] <= now < pending["expires"]):
        del record["repair"]
        return None
    return pending


def project(state, data, user, hass):
    for device, info in data["devices"].items():
        record = state["devices"][device]
        pending = current(state, record, int(time.time()))
        allowed = eligible(state, record, user, hass)
        if pending and pending["issuer"] == user.id and not allowed:
            del record["repair"]
        if not allowed:
            continue
        if pending and pending["issuer"] != user.id:
            # Only the current owner can manage repair. Never inherit a prior owner's challenge.
            del record["repair"]
            pending = None
        info["credentialRepair"] = (dict(state="confirm" if "challenge" in pending else "scan",
            id=pending["id"], expires=pending["expires"], attempts=pending["attempts"])
            if pending else dict(state="idle", id="", expires=0, attempts=0))


def manage(state, user, op, args, hass):
    fields = {"device", "expectedId", "expectedRevision"}
    require(set(args) == (fields | {"code"} if op == "repair_confirm" else fields))
    device = args["device"]
    record = state["devices"][device]
    now = int(time.time())
    pending = current(state, record, now)
    if not eligible(state, record, user, hass):
        if pending and pending["issuer"] == user.id:
            del record["repair"]
            return {"ok": False}
        raise PermissionError
    if (type(args["expectedRevision"]) is not int or args["expectedRevision"] != state["revision"]
            or args["expectedId"] != (pending["id"] if pending else "")):
        return {"ok": False}

    if op == "repair_begin":
        require(not pending)
        ticket = secrets.token_urlsafe(32)
        pending = record["repair"] = dict(id=secrets.token_hex(16), issuer=user.id, issued=now,
            expires=now+180, attempts=0, revision=state["revision"], ticket=digest(ticket))
        audit(state, user, op)
        return dict(id=pending["id"], expires=pending["expires"],
                    payload=dict(device=device, repairTicket=ticket))

    require(pending and pending["issuer"] == user.id)
    if op == "repair_cancel":
        del record["repair"]
    else:
        require(op == "repair_confirm" and "challenge" in pending)
        code = args["code"]
        require(type(code) is str and re.fullmatch("[a-fA-F0-9]{8}", code))
        if not secrets.compare_digest(digest(code.lower()), pending["challenge"]):
            pending["attempts"] += 1
            remaining = 3 - pending["attempts"]
            if not remaining:
                del record["repair"]
                audit(state, user, "repair_locked")
            return {"ok": False, "remaining": remaining}
        # Replace only the proof. Keep child, policy and message epochs, but retire
        # authorizations issued to the previous credential and its observations.
        record["keyHash"] = pending["candidate"]
        for key in ("repair", "accountSetup", "accountChecks", "sharedAccounts", "status", "last", "pauseReceipt", "rewardReceipt", *INSTALL_FIELDS):
            record.pop(key, None)
        state["requests"] = {rid:r for rid,r in state["requests"].items() if r["device"] != device}
        rule = state.get("rewardRules", {}).get(record["child"], {})
        if rule.get("device") == device:
            del state["rewardRules"][record["child"]]
    audit(state, user, op)
    return {"ok": True}


async def phone(state, device, proof, body, hass):
    """No policy, unlock decision or installation approval is returned by this exchange."""
    require(re.fullmatch("[a-f0-9]{32}", device) and re.fullmatch("[a-f0-9]{64}", proof))
    # A backup may have been taken after confirmation but before local promotion.
    # A matching probe can finish promotion after the hold, without releasing policy.
    record = (state.get("restorePending", {}).get(device) if "repairProbe" in body else None)
    if record is None:
        record = state["devices"][device]
    require(record["confirmed"] and not record.get("rollbackDetected") and "restoreHold" not in state)
    candidate = digest(proof)
    if "repairProbe" in body:
        require(set(body) == {"repairProbe"} and body["repairProbe"] is True
                and secrets.compare_digest(record["keyHash"], candidate))
        return {"repairReady": True}
    require(set(body) == {"repairTicket", "status"} and set(body["status"]) == {"revision"})
    revision = body["status"]["revision"]
    require(type(revision) is int and 0 < revision <= state["revision"])
    ticket = body["repairTicket"]
    require(type(ticket) is str and re.fullmatch("[a-zA-Z0-9_-]{43}", ticket))
    pending = record.get("repair")
    require(pending and "ticket" in pending and secrets.compare_digest(pending["ticket"], digest(ticket)))
    require(not secrets.compare_digest(record["keyHash"], candidate))
    user = await hass.auth.async_get_user(pending["issuer"])
    if not current(state, record, int(time.time())) or not eligible(state, record, user, hass):
        record.pop("repair", None)
        return {"repairRejected": True}
    del pending["ticket"]
    code = secrets.token_hex(4)
    pending.update(candidate=candidate, challenge=digest(code))
    return {"repairPending": True, "confirmation": code}
