"""Parent-initiated, user-present Google setup. No Google credentials or tokens."""
import re
import secrets
import time

from .policy import require

RIGHTS = {"devices", "manage"}
TYPES = {"personal", "workspace", "school", "supervised"}
CHECKS = {"owner", "restricted", "otherAdmin", "emmInstalled", "androidPolicy", "google",
          "relay", "camera", "sms", "images", "notifications", "location", "precise"}
ACTIVE = {"queued", "review", "opening"}


def allowed(state, uid):
    return RIGHTS.issubset(state["permissions"].get(uid, ()))


def audit(state, user, action):
    now = int(time.time())
    recent = [e for e in state["events"] if e["at"] > now-2592000][-499:]
    state["events"] = recent + [dict(actor=user, operation="account_"+action, at=now)]


def project(state, uid, data):
    if not allowed(state, uid):
        return
    for key, info in data["devices"].items():
        if not info["confirmed"] or info.get("rollbackDetected"):
            continue
        record = state["devices"][key]
        info["accountChecks"] = record.get("accountChecks", {})
        snapshot = record.get("sharedAccounts", {})
        if snapshot.get("until", 0) > int(time.time()):
            info["sharedAccounts"] = snapshot
        if request := record.get("accountSetup"):
            info["accountSetup"] = public(request)


def public(request):
    value = {k: request[k] for k in ("id", "kind", "email", "action", "stage", "until")}
    if value["stage"] in ACTIVE and value["until"] <= int(time.time()):
        value["stage"] = "expired"
    if value["until"] <= int(time.time()):
        value["email"] = ""
    return value


def manage(state, uid, args):
    if not allowed(state, uid):
        raise PermissionError
    record = state["devices"][args["device"]]
    require(record["confirmed"] and not record.get("rollbackDetected") and not record.get("repair"))
    require(args["device"] not in state.get("restorePending", {}))
    previous = record.get("accountSetup", {})
    require(args["expectedId"] == previous.get("id", ""))
    action = args["action"]
    if action == "cancel":
        require(previous and set(args) == {"action", "device", "expectedId"})
        del record["accountSetup"]
    else:
        require(set(args) == {"action", "device", "expectedId", "kind", "email", "reviewed"})
        require(action in ("add", "remove") and args["kind"] in TYPES)
        require(not previous or public(previous)["stage"] not in ACTIVE)
        email = args["email"]
        require(isinstance(email, str) and len(email) <= 254 and
                re.fullmatch(r"[A-Za-z0-9_+.-]{1,64}@[A-Za-z0-9-]+(?:[.][A-Za-z0-9-]+)+", email))
        require(args["reviewed"] is True)
        now = int(time.time())
        report = record.get("accountChecks", {})
        require(0 <= now-report.get("at", 0) <= 1800)
        require(not report["restricted"] and not report["otherAdmin"] and report["google"])
        record["accountSetup"] = dict(id=secrets.token_hex(16), email=email, kind=args["kind"],
                                      action=action, stage="queued", issuer=uid, until=now+900)
    audit(state, uid, action)
    return {"ok": True}


async def sync(state, device, body, reply, auth):
    if "policy" not in reply:
        return
    record = state["devices"][device]
    checks = body.get("accountChecks")
    valid = isinstance(checks, dict) and set(checks) == CHECKS and all(type(v) is bool for v in checks.values())
    if valid:
        record["accountChecks"] = dict(checks, at=int(time.time()))
    reply["accountSupport"] = True
    if record.get("sharedAccounts", {}).get("until", 0) <= int(time.time()):
        record.pop("sharedAccounts", None)
    if body.get("accountParent") is True and "shareAccounts" in body:
        names = body["shareAccounts"]
        if (isinstance(names, list) and len(names) <= 20 and
                all(isinstance(value, str) and len(value) <= 254 and value.isprintable()
                    and re.fullmatch(r"[^ @]+@[^ @]+[.][^ @]+", value) for value in names)):
            record["sharedAccounts"] = dict(names=sorted(set(names)), until=int(time.time())+900)
            reply["accountsShared"] = True
    request = record.get("accountSetup")
    if not request:
        return
    user = await auth.async_get_user(request["issuer"])
    if (not user or not user.is_active or user.system_generated or not allowed(state, user.id)
            or record.get("repair")):
        del record["accountSetup"]
        return
    if request["until"] <= int(time.time()):
        request["email"] = ""
        return
    if request["stage"] not in ACTIVE or body.get("accountParent") is not True:
        return
    if "accountCommand" in body:
        command = body["accountCommand"]
        if not isinstance(command, dict) or command.get("id") != request["id"]:
            return
        step = command.get("step")
        if step == "open" and request["stage"] == "review":
            report = record.get("accountChecks", {})
            if (not report.get("google") or report["otherAdmin"] or report["restricted"]
                    or not valid):
                return
            request["stage"] = "opening"
            reply["accountOpen"] = request["id"]
        elif step in ("confirmed", "cancelled", "failed") and request["stage"] == "opening":
            request["stage"] = step
        else:
            return
        audit(state, user.id, request["stage"])
    elif request["stage"] == "queued":
        request["stage"] = "review"
    reply["accountSetup"] = public(request)
