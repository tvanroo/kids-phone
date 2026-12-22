"""Kids Phone. Preview for isolated households."""
import asyncio
import hashlib
from copy import deepcopy
from inspect import isawaitable
import json
import secrets
import time
from pathlib import Path

async def async_setup_entry(hass, entry):
    import segno
    import voluptuous as vol
    from aiohttp import web
    from homeassistant.components import panel_custom, websocket_api
    from homeassistant.components.http import HomeAssistantView
    from homeassistant.helpers.storage import Store
    from homeassistant.helpers import entity_registry
    from homeassistant.auth.permissions.const import POLICY_READ
    from homeassistant.exceptions import HomeAssistantError
    from . import accounts, backup, directory, pauses, rewards, switches, restore, repair, portable
    from .policy import RIGHTS, Household, initial, effective, attach_boundary, companion_health, digest

    from .policy import STUDIO_RIGHTS, phone_observation, report_health, restricted_zones, parent_requests

    def mobile_entities(user):
        registry=entity_registry.async_get(hass)
        return {item.entity_id:item.device_id for item in registry.entities.values()
                if item.platform=="mobile_app" and item.device_id and not item.disabled
                and item.entity_id.partition(".")[0] in ("device_tracker","sensor","binary_sensor")
                and user.permissions.check_entity(item.entity_id,POLICY_READ)}


    # A comparison value only. Never accept this as proof of access.
    session_salt=secrets.token_hex(32)
    def access_stamp(user,rights,state):
        scope=[session_salt,user.id,user.is_owner is True,sorted(rights)]
        if "location" in rights:
            zones=set(hass.states.async_entity_ids("zone"))
            for profile in state["profiles"].values():
                zones.update(profile["zones"])
            for child in state["children"].values():
                zones.update(child["overrides"].get("zones",()))
            scope.append(sorted(z for z in zones if user.permissions.check_entity(z.lower(),POLICY_READ)))
            scope.append(sorted(mobile_entities(user).items()))
        return digest(json.dumps(scope,separators=(",",":")))

    def report_stamp(user, rights, state, snapshot=None, contact_reports=None, observations=None):
        from .studio import recent_report
        # Bind only the agent observations this user can read. Never include
        # Companion data, requests, grant IDs or enrollment credentials.
        now = int(time.time())
        scope = [session_salt, user.id, state["revision"]]
        for device, record in sorted(state["devices"].items()):
            if not record["confirmed"]:
                continue
            policy = effective(state, record["child"])
            last = record.get("last")
            health = (snapshot[device]["freshness"] if snapshot is not None
                      else report_health(last, now, policy["staleMinutes"]))
            view = phone_observation(record.get("status"),rights,policy,health)
            status = view["status"] or {}
            if view.get("schoolConfigured"):
                base = state["profiles"][state["children"][record["child"]]["profile"]]
                def readable(zone):
                    return user.permissions.check_entity(zone.lower(), POLICY_READ)
                if restricted_zones(base, rights, readable) or restricted_zones(policy, rights, readable):
                    view.pop("schoolConfigured")
                    status.pop("schoolAccess", None)
            if (STUDIO_RIGHTS.issubset(rights) and not record.get("rollbackDetected")
                    and record["child"] in state.get("studio",{}).get("assignments",{})
                    and recent_report(record,now).get("revision")==state["revision"]):
                view["studioStatus"]=record["studioStatus"]
            if observations is not None:
                observations[device] = dict(child=record["child"], last=last, freshness=health,
                    rollbackDetected=record.get("rollbackDetected") is True, **view)
            if contact_reports is not None and "contacts" in rights:
                revision = status.get("revision")
                receipt = ("hold" if record.get("rollbackDetected") else
                           "missing" if revision is None or health == "missing" else
                           "pending" if revision != state["revision"] else
                           "current" if health == "recent" else "stale")
                contact_reports.append(dict(child=record["child"], suffix=device[-6:], receipt=receipt))
            scope.append([device, record["child"], last, health, view, record.get("rollbackDetected") is True])
        return digest(json.dumps(scope, sort_keys=True, separators=(",",":")))

    if "kids_phone" in hass.data:
        return False
    store=Store(hass,1,"kids_phone.household",private=True,atomic_writes=True)
    state=await store.async_load()
    # Hold restored data before registering any action, panel or sync endpoint.
    archived = await backup.startup_marker(hass)
    if archived or await restore.marked(hass):
        state=restore.quarantine(state)
        await store.async_save(state)
        if await Store(hass,1,"kids_phone.household",private=True,read_only=True).async_load()!=state:
            raise RuntimeError("Could not persist Kids Phone restore hold")
        if archived:
            await backup.consume(hass, archived)
    household=Household(state)
    lock=asyncio.Lock()
    contact_event = asyncio.Event()

    def contact_stamp(state, child=None):
        requests = sorted(key for key, entry in state.get("suggestions", {}).items()
                          if child is None or entry["child"] == child)
        return digest(json.dumps([session_salt, child, state["revision"], requests]))

    async def contact_wait(device, proof, stamp):
        # Never hold the household lock across a network wait. Only a normal
        # authenticated sync can supply new contacts or change texting rights.
        if not isinstance(stamp, str) or len(stamp) != 64:
            raise PermissionError
        deadline = asyncio.get_running_loop().time() + 20
        while True:
            async with lock:
                await reconcile()
                state = household.state
                record = (state or {}).get("devices", {}).get(device)
                if (not record or not record["confirmed"] or record.get("rollbackDetected")
                        or "restoreHold" in state or device in state.get("restorePending", {})
                        or not secrets.compare_digest(record["keyHash"], digest(proof))):
                    raise PermissionError
                if stamp != contact_stamp(state, record["child"]):
                    return {"changed": True}
                event = contact_event
            try:
                await asyncio.wait_for(event.wait(), deadline - asyncio.get_running_loop().time())
            except TimeoutError:
                return {"changed": False}

    errors=(KeyError,TypeError,ValueError,AttributeError,PermissionError,IndexError)

    def pending_event(previous, state, reply):
        """Called under the household lock, only for an authenticated phone sync."""
        if not state.get("requestEvents"):
            return None
        decision=reply.get("decision",{})
        rid=decision.get("id")
        if not rid or rid in previous["requests"]:
            return None
        req=state["requests"].get(rid)
        if not req or req["state"]!="pending" or req["kind"] not in ("time","unlock","schedule","contact","app","install"):
            return None
        now=int(time.time())
        if req["until"]<=now:
            return None
        # Keep retries silent even after normal request pruning or an HA restart.
        device=state["devices"][req["device"]]
        receipts={k:v for k,v in device.get("requestReceipts",{}).items() if v>now}
        key=digest(rid)
        if key in receipts:
            return None
        receipts[key]=now+86400
        device["requestReceipts"]=receipts
        return req["kind"]

    class StorageError(Exception):
        """The transaction could not be verified."""

    async def check_issuer(device, state=None):
        issuer=await hass.auth.async_get_user(device["issuer"])
        if not issuer or not issuer.is_active or issuer.system_generated:
            raise PermissionError

        if state is not None:
            rights=state["permissions"].get(device["issuer"],())
            if not {"contacts","location","manage","devices"}.issubset(rights):
                raise PermissionError
            profile=state["children"][device["child"]]["profile"]
            for zone in state["profiles"][profile]["zones"]:
                if not issuer.permissions.check_entity(zone.lower(),POLICY_READ):
                    raise PermissionError
            for zone in effective(state,device["child"])["zones"]:
                if not issuer.permissions.check_entity(zone,POLICY_READ) or zone not in hass.states.async_entity_ids("zone"):
                    raise PermissionError

    # Only one write may be in flight. A cancelled caller must not cancel the
    # executor write or allow the next request to start from an older snapshot.
    pending_write = None
    persisted = deepcopy(state)

    async def save_candidate(candidate):
        try:
            await store.async_save(candidate.state)
        except (OSError, HomeAssistantError):
            # The write may already have committed. Only readback can decide.
            return

    async def reconcile():
        nonlocal pending_write, persisted, contact_event
        if pending_write is None:
            return True
        writer, candidate, notify = pending_write
        await asyncio.shield(writer)
        try:
            reader = Store(hass, 1, "kids_phone.household", private=True, read_only=True)
            saved = await reader.async_load()
        except (OSError, HomeAssistantError) as err:
            raise StorageError from err
        if saved != candidate.state:
            if saved != persisted:
                # Unknown snapshot. Refuse reads and writes until verified.
                raise StorageError
            pending_write = None
            return False
        previous = household.state or {}
        if (previous.get("revision") != saved.get("revision")
                or previous.get("suggestions") != saved.get("suggestions")):
            contact_event.set()
            contact_event = asyncio.Event()
        persisted = saved
        household.state = candidate.state
        household.tickets = candidate.tickets
        pending_write = None
        if notify:
            hass.bus.async_fire("kids_phone_request_pending", {"kind":notify})
        return True

    async def validate_owner(state):
        # An owner grant follows the native role. Explicit grants to other
        # parents survive a change of owner.
        if not state or "restoreHold" in state or "ownerGrant" not in state:
            return
        uid = state["ownerGrant"]
        user = await hass.auth.async_get_user(uid)
        if (not user or user.id != uid or user.is_owner is not True
                or not user.is_active or user.system_generated):
            state["permissions"].pop(uid, None)
            del state["ownerGrant"]

    async def change(callback, *, phone=False, request_device=None, claims=None):
        nonlocal pending_write
        async with lock:
            await reconcile()
            candidate=Household(deepcopy(household.state))
            candidate.tickets=household.tickets.copy()
            await validate_owner(candidate.state)
            response=callback(candidate)
            if isawaitable(response):
                response=await response
            if phone and response.get("pending"):
                await check_issuer(candidate.state["devices"][request_device],candidate.state)
            if phone:
                if "addressBook" in response:
                    # Formatting metadata only. Keep the signed-in phone's policy revision unchanged.
                    child = candidate.state["devices"][request_device]["child"]
                    response["contactStamp"] = contact_stamp(candidate.state, child)
                    country = directory.book(candidate.state).get("country") or hass.config.country
                    if country and country.upper() in directory.REGIONS:
                        response["contactCountry"] = country.upper()
                decision=response.get("decision",{})
                if decision.get("kind")=="unlock" and decision["state"]=="approved":
                    req=candidate.state["requests"][decision["id"]]
                    user=await hass.auth.async_get_user(req["issuer"])
                    if not user or not user.is_active or user.system_generated or req["until"]<=int(time.time()):
                        req.update(state="expired",minutes=0)
                        decision.update(state="expired",minutes=0)
                for field in ("timeGrant","scheduleGrant","contactGrant","appGrant","installGrant"):
                    if field not in response:
                        continue
                    grant=response[field]
                    rid=grant["id"]
                    issuer=candidate.state["requests"][rid]["issuer"]
                    user=await hass.auth.async_get_user(issuer)
                    now=int(time.time())
                    if not user or not user.is_active or user.system_generated or grant["until"]<=now:
                        del candidate.state["requests"][rid]
                        del response[field]
                        if response.get("decision",{}).get("id")==rid:
                            response["decision"].update(state="expired",minutes=0,until=now)
                for kind in ("apk","platform"):
                    field=kind+"Approval"
                    if field not in response:
                        continue
                    # Recheck the human issuer under the transaction lock on every delivery.
                    device=candidate.state["devices"][request_device]
                    issuer=device[field]["issuer"]
                    user=await hass.auth.async_get_user(issuer)
                    now=int(time.time())
                    handoff=device[field].get("handoff")
                    if (not user or not user.is_active or user.system_generated
                            or (handoff and response.get("installGrant",{}).get("id")!=handoff)
                            or response[field]["until"]<=now):
                        response.pop(field)
                        device.pop(field)
                    elif claims.get(kind+"Claim")==response[field]["id"]:
                        # Consume before returning authority. An interrupted response
                        # requires a fresh approval, even after an agent restart.
                        device.pop(field)
                        response[kind+"Claimed"]=response[field]["id"]
                        if kind=="platform":
                            # The claim carries a pre-install report. Only a later sync
                            # can supply evidence about the installed versions.
                            device["lastPlatformClaim"]={"version":response[field]["version"],
                                                         "at":now,"reported":False}
                        events=[e for e in candidate.state["events"] if e["at"]>now-2592000][-499:]
                        candidate.state["events"]=events+[{"at":now,"actor":issuer,"operation":kind+"_claim"}]
            if phone:
                await accounts.sync(candidate.state, request_device, claims or {}, response, hass.auth)
                await rewards.deliver(candidate.state,request_device,response,hass.auth)
                await pauses.deliver(candidate.state,request_device,response,hass.auth)
            notify=pending_event(household.state,candidate.state,response) if phone else None
            if candidate.state!=household.state:
                pending_write = (hass.async_create_task(save_candidate(candidate)), candidate, notify)
                if not await reconcile():
                    raise StorageError
            else:
                household.tickets = candidate.tickets
            return response

    async def activate_profile(call):
        try:
            if not await change(lambda h: switches.activate(h,call.data["rule"],call.context.user_id,hass)):
                raise PermissionError
        except (StorageError,*errors) as exc:
            raise HomeAssistantError("Check the profile switch, permissions and household storage.") from exc

    hass.services.async_register("kids_phone","activate_profile",activate_profile,
        schema=vol.Schema({vol.Required("rule"):vol.All(str,vol.Match(r"^[0-9a-f]{32}$"))}))

    async def grant_reward(call):
        try:
            if not await change(lambda h: rewards.activate(h.state,call.data["rule"],call.context.user_id,hass.auth)):
                raise PermissionError
        except (StorageError,*errors) as exc:
            raise HomeAssistantError("Check reward eligibility, pending requests and household storage.") from exc

    hass.services.async_register("kids_phone","grant_reward",grant_reward,
        schema=vol.Schema({vol.Required("rule"):vol.All(str,vol.Match(r"^[0-9a-f]{32}$"))}))

    async def pause_apps(call):
        try:
            await change(lambda h: pauses.activate(h.state,call.data["rule"],call.context.user_id,hass.auth))
        except (StorageError,*errors) as exc:
            raise HomeAssistantError("Check the pause rule, permissions and household storage.") from exc

    hass.services.async_register("kids_phone","pause_apps",pause_apps,
        schema=vol.Schema({vol.Required("rule"):vol.All(str,vol.Match(r"^[0-9a-f]{32}$"))}))

    @websocket_api.websocket_command({
        vol.Required("type"):"kids_phone/manage",
        vol.Required("op"):str, vol.Optional("args",default={}):dict,
    })
    @websocket_api.async_response
    async def manage(hass, connection, msg):
        async def action(h):
            current=await hass.auth.async_get_user(connection.user.id)
            if current is not connection.user or not current.is_active or current.system_generated:
                raise PermissionError
            if h.state is None:
                if current.is_owner is not True: raise PermissionError
                if msg["op"]=="read": return {"setup":True}
                if msg["op"]!="claim": raise PermissionError
                h.state=initial(connection.user.id)
                h.state["ownerGrant"]=current.id
                return {"ok":True}
            uid=connection.user.id
            op=msg["op"]
            if "restoreHold" in h.state:
                return await restore.held(h.state,current,op,msg["args"],hass)
            if op in ("repair_begin","repair_confirm","repair_cancel"):
                return repair.manage(h.state,current,op,msg["args"],hass)
            if op in ("restore_confirm","restore_discard"):
                return restore.review(h.state,current,op,msg["args"],hass)
            def admin():
                return h.admin(uid,op,msg["args"],
                               can_read_zone=lambda z: connection.user.permissions.check_entity(z.lower(),POLICY_READ),
                               zone_exists=lambda z: z in hass.states.async_entity_ids("zone"))
            grants=h.state["permissions"]
            if op=="access":
                args=msg["args"]
                if (not grants.get(uid) or set(args) - {"reports", "contactStamp", "phoneStamp"}
                        or ("phoneStamp" in args and (not args.get("reports") or
                            not isinstance(args["phoneStamp"],str) or len(args["phoneStamp"])!=64))
                        or args.get("reports", True) is not True):
                    raise PermissionError
                result={"accessStamp":access_stamp(current,grants[uid],h.state)}
                if "contactStamp" in args:
                    if "contacts" not in grants[uid] or not isinstance(args["contactStamp"], str):
                        raise PermissionError
                    stamp = contact_stamp(h.state)
                    if stamp != args["contactStamp"]:
                        result.update(contactStamp=stamp, suggestions=h.state.get("suggestions", {}),
                                      revision=h.state["revision"])
                if args.get("reports"):
                    reports = None
                    if "contactStamp" in args:
                        reports = []
                        result.update(contactReports=reports, revision=h.state["revision"])
                    if "phoneStamp" in args and "unlock" in grants[uid]:
                        result["parentRequests"]=parent_requests(h.state,int(time.time()))
                    observations = {} if "phoneStamp" in args else None
                    result["reportStamp"]=report_stamp(current,grants[uid],h.state,
                        contact_reports=reports, observations=observations)
                    if observations is not None and result["reportStamp"]!=args["phoneStamp"]:
                        result.update(phoneReports=observations, revision=h.state["revision"])
                return result
            can_notify={"manage","unlock"}.issubset(grants.get(uid,()))
            if op in ("switch_preview","switch_arm","switch_cancel","switch_approve"):
                return await switches.manage(h,current,op,msg["args"],hass)
            if op in ("reward_arm","reward_cancel"):
                return await rewards.configure(h.state,current,op,msg["args"],hass.auth)
            if op in ("pause_rule","pause_stop"):
                if not pauses.permitted(h.state,uid):
                    raise PermissionError
                child=msg["args"]["child"]
                if not pauses.authorized(h.state,child,current):
                    raise PermissionError
                return pauses.configure(h.state,uid,op,msg["args"])
            if op=="account_setup":
                return accounts.manage(h.state, uid, msg["args"])
            if op=="request_events":
                args=msg["args"]
                if not can_notify or set(args)!={"enabled"} or type(args["enabled"]) is not bool:
                    raise PermissionError
                h.state["requestEvents"]=args["enabled"]
                now=int(time.time())
                events=[e for e in h.state["events"] if e["at"]>now-2592000][-499:]
                operation="request_events_on" if args["enabled"] else "request_events_off"
                h.state["events"]=events+[{"at":now,"actor":uid,"operation":operation}]
                return {"ok":True}
            # Discovery grants no rights. Re-read HA's directory while holding
            # the same household lock for the explicit recovery operation.
            if op in ("read","recover") and connection.user.is_owner is True:
                users=await hass.auth.async_get_users()
                active={u.id:u for u in users if u.is_active and not u.system_generated}
                if uid not in active or not active[uid].is_owner:
                    raise PermissionError
                complete=set(RIGHTS)
                orphaned=not any(complete.issubset(grants.get(user,())) for user in active)
                if op=="recover":
                    if not orphaned or set(msg["args"])!={"confirm"} or msg["args"]["confirm"] is not True:
                        raise PermissionError
                    h.state["permissions"]={key:v for key,v in grants.items() if key in active}
                    h.state["permissions"][uid]=list(RIGHTS)
                    h.state["ownerGrant"]=uid
                    h.tickets={key:v for key,v in h.tickets.items() if v[2] in active}
                    h.state["devices"]={key:d for key,d in h.state["devices"].items()
                                        if d["confirmed"] or d.get("issuer") in active}
                    now=int(time.time())
                    events=[e for e in h.state["events"] if e["at"]>now-2592000][-499:]
                    h.state["events"]=events+[{"at":now,"actor":uid,"operation":"recover"}]
                    return {"ok":True}
                if orphaned:
                    # Keep cleanup of inactive parents and pending enrollments
                    # explicit for households with no remaining full parent.
                    data=admin() if grants.get(uid) else {}
                    return dict(data,recovery=True)
                grants[uid]=list(RIGHTS)
                h.state["ownerGrant"]=uid
            if op=="recover": raise PermissionError
            if op=="confirm" and uid in grants and "devices" in grants[uid]:
                await check_issuer(h.state["devices"][msg["args"]["device"]],h.state)
            if op=="permissions":
                target=await hass.auth.async_get_user(msg["args"]["user"])
                if not target or not target.is_active or target.system_generated or target.is_owner is True:
                    raise PermissionError
            if op=="companion":
                current=h.state["devices"][msg["args"]["device"]].get("companion")
                if current and not connection.user.permissions.check_entity(current,POLICY_READ):
                    raise PermissionError
                tracker=msg["args"].get("tracker")
                if tracker and tracker not in mobile_entities(connection.user):
                    raise PermissionError
            data=admin()
            if op=="apk_approval" and not msg["args"].get("cancel"):
                grant=h.state["devices"][msg["args"]["device"]]["apkApproval"]
                if handoff:=grant.get("handoff"):
                    await check_issuer(h.state["requests"][handoff])
                    if grant["until"]<=int(time.time()):
                        raise PermissionError
            if op=="permissions":
                target=msg["args"]["user"]
                if not accounts.allowed(h.state,target):
                    for record in h.state["devices"].values():
                        if record.get("accountSetup",{}).get("issuer")==target:
                            del record["accountSetup"]
                if not set(RIGHTS).issubset(grants.get(target,())):
                    for record in h.state["devices"].values():
                        if record.get("repair",{}).get("issuer")==target:
                            del record["repair"]
                if h.state.get("switchRules") and not set(RIGHTS).issubset(grants.get(target,())):
                    h.state["switchRules"]={name:rule for name,rule in h.state["switchRules"].items()
                                            if rule["issuer"]!=target}
                if h.state.get("rewardRules"):
                    issuer=await hass.auth.async_get_user(target)
                    h.state["rewardRules"]={name:rule for name,rule in h.state["rewardRules"].items()
                                            if rule["issuer"]!=target or rewards.authorized(h.state,name,issuer)}
                if not pauses.permitted(h.state,target):
                    h.state["pauseRules"]={name:rule for name,rule in h.state.get("pauseRules",{}).items()
                                          if rule["issuer"]!=target}
            if op=="read":
                if current.is_owner is True and set(RIGHTS).issubset(grants.get(uid,())) and h.state.get("restorePending"):
                    data["restorePhones"]=restore.waiting(h.state)
                if current.is_owner is True and portable.eligible(h,uid):
                    data["canImportFamily"]=True
                if current.is_owner is True and portable.can_export(h,uid):
                    data["canExportFamily"]=True
                accounts.project(h.state, uid, data)
                if "unlock" in data["rights"]:
                    data["parentRequests"]=parent_requests(h.state,int(time.time()))
                data["livePhoneReports"]=True
                reports = data.setdefault("contactReports", []) if "contacts" in data["rights"] else None
                data["reportStamp"]=report_stamp(current,data["rights"],h.state,data["devices"],reports)
                repair.project(h.state,data,current,hass)
                await rewards.project(h.state,data,hass.auth)
                await pauses.project(h.state,data,hass.auth)
                # Bind reviews after invalid activations have been cleared.
                await switches.project(h.state,data,current,hass)
            if op=="read" and "contacts" in data.get("rights", []):
                data["contactStamp"] = contact_stamp(h.state)
            if op=="read" and can_notify:
                data["requestEvents"]=h.state.get("requestEvents",False)
            return data
        try:
            if msg["op"]=="access":
                # No copy, write, dashboard payload or audit event for a heartbeat.
                async with lock:
                    await reconcile()
                    if household.state and household.state.get("ownerGrant")==connection.user.id and connection.user.is_owner is not True:
                        raise PermissionError
                    data=await action(household)
            else:
                data=await change(action)
            # Legacy panels treat every successful WebSocket response as a saved change.
            if data.get("ok") is False and not (
                (msg["op"] in ("restore_confirm","repair_confirm") and "remaining" in data) or
                msg["op"]=="confirm" and msg["args"].get("reportAttempts") is True
            ):
                raise ValueError
            if msg["op"]=="read" and data.get("rights"):
                data["accessStamp"]=access_stamp(connection.user,data["rights"],household.state)
            if msg["op"]=="read" and "location" in data.get("rights",[]):
                data["availableZones"]=sorted(zone for zone in hass.states.async_entity_ids("zone")
                    if connection.user.permissions.check_entity(zone,POLICY_READ))
                entities=mobile_entities(connection.user)
                data["trackers"]=sorted(k for k in entities if k.startswith("device_tracker."))
                for device in data["devices"].values():
                    tracker=device.get("companion")
                    if not tracker: continue
                    if tracker not in entities:
                        device.pop("companion")
                        if not connection.user.permissions.check_entity(tracker,POLICY_READ):
                            device["trackerRestricted"]=True
                        device["companionHealth"]={"tracker":{"status":"unavailable"},"sensors":[]}
                        continue
                    sensors=[k for k,group in entities.items() if group==entities[tracker] and
                             k.startswith(("sensor.","binary_sensor."))]
                    device["companionHealth"]=companion_health(tracker,sensors,hass.states.get,
                        device["staleMinutes"],int(time.time()))
            if msg["op"] in ("pair","repair_begin"):
                payload=data.pop("payload") if msg["op"]=="repair_begin" else data
                raw=json.dumps(payload,separators=(",",":"))
                qr=await hass.async_add_executor_job(lambda: segno.make(raw).png_data_uri(scale=5))
                data=dict(data,qr=qr) if msg["op"]=="repair_begin" else {"qr":qr}
            connection.send_result(msg["id"],data)
        except StorageError:
            connection.send_error(msg["id"],"storage_error","Storage could not be verified. Refresh status before retrying.")
        except PermissionError:
            connection.send_error(msg["id"],"access_denied","Check Kids Phone permissions.")
        except errors:
            connection.send_error(msg["id"],"invalid_request","Check permissions, settings and expiration.")

    import_lock=asyncio.Lock()

    class ExportFamily(HomeAssistantView):
        url="/api/kids_phone/export_family"
        name="api:kids_phone:export_family"
        requires_auth=True

        async def post(self,request):
            user=request["hass_user"]
            if request.content_type!="application/json" or not 0<(request.content_length or 0)<=4096:
                return web.Response(status=400)
            try:
                body=await request.json()
                if type(body) is not dict or set(body)!={"phrase","revision"} or type(body["revision"]) is not int:
                    return web.Response(status=400)

                async def snapshot():
                    async with lock:
                        if not await reconcile():
                            raise StorageError
                        current=await hass.auth.async_get_user(user.id)
                        if (current is not user or not current.is_active or current.system_generated
                                or current.is_owner is not True or not portable.can_export(household,current.id)):
                            raise PermissionError
                        if household.state["revision"]!=body["revision"]:
                            raise ValueError
                        return household.state

                if import_lock.locked():
                    return web.Response(status=409)
                async with import_lock:
                    # The store swaps state on commit. Do expensive work outside the sync lock.
                    state=await snapshot()
                    try:
                        result={"archive":await hass.async_add_executor_job(portable.export_family,state,body["phrase"])}
                    except portable.UnsupportedSettings as exc:
                        result={"unavailable":str(exc)}
                    await snapshot()
                    return web.json_response(result,headers={"Cache-Control":"no-store"})
            except PermissionError:
                return web.Response(status=403)
            except StorageError:
                return web.Response(status=503)
            except (*errors,OverflowError,RecursionError):
                return web.Response(status=400)

    class ImportFamily(HomeAssistantView):
        url="/api/kids_phone/import_family"
        name="api:kids_phone:import_family"
        requires_auth=True

        async def post(self,request):
            user=request["hass_user"]

            async def authorize(h):
                current=await hass.auth.async_get_user(user.id)
                if (current is not user or not current.is_active or current.system_generated
                        or current.is_owner is not True or not portable.eligible(h,current.id)):
                    raise PermissionError

            if request.content_type!="application/json" or not 0<(request.content_length or 0)<=1410000:
                return web.Response(status=400)
            try:
                await authorize(household)
                body=await request.json()
                if type(body) is not dict or set(body)!={"archive","phrase","confirm"} or type(body["confirm"]) is not bool:
                    return web.Response(status=400)
                if import_lock.locked():
                    return web.Response(status=409)
                async with import_lock:
                    await authorize(household)
                    candidate,summary=await hass.async_add_executor_job(
                        portable.prepare,user.id,body["archive"],body["phrase"])
                    async def apply(h):
                        await authorize(h)
                        if body["confirm"]:
                            h.state=candidate
                        return summary
                    return web.json_response(await change(apply),headers={"Cache-Control":"no-store"})
            except PermissionError:
                return web.Response(status=403)
            except StorageError:
                return web.Response(status=503)
            except (*errors,OverflowError,RecursionError):
                return web.Response(status=400)

    class DeviceView(HomeAssistantView):
        url="/api/kids_phone/sync"
        name="api:kids_phone:sync"
        requires_auth=False  # Per-device proof, never a Home Assistant login.
        async def post(self,request):
            if not request.content_length or request.content_length>16384:
                return web.Response(status=413)
            try:
                body=await request.json()
                device=request.headers["X-Device"]
                proof=request.headers["X-Device-Proof"]
                if type(body) is dict and set(body) == {"contactWait"}:
                    reply = await contact_wait(device, proof, body["contactWait"])
                elif type(body) is dict and ("repairTicket" in body or "repairProbe" in body):
                    reply=await change(lambda h:repair.phone(h.state,device,proof,body,hass))
                    if reply.get("repairRejected"):
                        return web.Response(status=403)
                else:
                    reply=await change(lambda h:h.phone(device,proof,body),phone=True,request_device=device,claims=body)
                    attach_boundary(reply,hass.states.get)
            except StorageError:
                return web.Response(status=503)
            except errors:
                return web.Response(status=403)
            return web.json_response(reply,headers={"Cache-Control":"no-store"})

    # Change the module URL on upgrades, including clients with a cached legacy asset.
    panel_path = Path(__file__).with_name("panel.js")
    version = hashlib.sha256(await hass.async_add_executor_job(panel_path.read_bytes)).hexdigest()[:16]

    class PanelScript(HomeAssistantView):
        url = "/kids-phone-assets/panel.js"
        name = "kids_phone:panel_script"
        requires_auth = False  # Same public, fixed asset as the previous static route.

        async def get(self, request):
            # Dashboard-only replacements can also happen between Core starts.
            body = await hass.async_add_executor_job(panel_path.read_bytes)
            return web.Response(body=body, content_type="text/javascript",
                                headers={"Cache-Control": "no-store"})

    hass.http.register_view(PanelScript())
    await panel_custom.async_register_panel(hass,"kids-phone","kids-phone-panel",
        sidebar_title="Kids Phone",sidebar_icon="mdi:cellphone-lock",
        module_url=f"{PanelScript.url}?v={version}")
    websocket_api.async_register_command(hass,manage)
    hass.http.register_view(ExportFamily())
    hass.http.register_view(ImportFamily())
    hass.http.register_view(DeviceView())
    hass.data["kids_phone"]=household
    return True
