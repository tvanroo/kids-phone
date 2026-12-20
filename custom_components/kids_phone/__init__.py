"""Kids Phone. Preview for isolated households."""
import asyncio
from copy import deepcopy
from inspect import isawaitable
import json
import time
from pathlib import Path

async def async_setup_entry(hass, entry):
    import segno
    import voluptuous as vol
    from aiohttp import web
    from homeassistant.components import panel_custom, websocket_api
    from homeassistant.components.http import StaticPathConfig, HomeAssistantView
    from homeassistant.helpers.storage import Store
    from homeassistant.helpers import entity_registry
    from homeassistant.auth.permissions.const import POLICY_READ
    from .policy import RIGHTS, Household, initial, attach_boundary, companion_health

    def mobile_entities(user):
        registry=entity_registry.async_get(hass)
        return {item.entity_id:item.device_id for item in registry.entities.values()
                if item.platform=="mobile_app" and item.device_id and not item.disabled
                and item.entity_id.partition(".")[0] in ("device_tracker","sensor","binary_sensor")
                and user.permissions.check_entity(item.entity_id,POLICY_READ)}


    if "kids_phone" in hass.data:
        return False
    store=Store(hass,1,"kids_phone.household",private=True)
    state=await store.async_load()
    household=Household(state)
    lock=asyncio.Lock()
    errors=(KeyError,TypeError,ValueError,AttributeError,PermissionError,IndexError)

    async def change(callback):
        async with lock:
            candidate=Household(deepcopy(household.state))
            candidate.tickets=household.tickets.copy()
            response=callback(candidate)
            if isawaitable(response):
                response=await response
            if candidate.state!=household.state:
                await store.async_save(candidate.state)
            household.state=candidate.state
            household.tickets=candidate.tickets
            return response

    @websocket_api.websocket_command({
        vol.Required("type"):"kids_phone/manage",
        vol.Required("op"):str, vol.Optional("args",default={}):dict,
    })
    @websocket_api.async_response
    async def manage(hass, connection, msg):
        async def action(h):
            if connection.user.is_active is False or connection.user.system_generated is True:
                raise PermissionError
            if h.state is None:
                if not connection.user.is_admin: raise PermissionError
                if msg["op"]=="read": return {"setup":True}
                if msg["op"]!="claim": raise PermissionError
                h.state=initial(connection.user.id)
                return {"ok":True}
            uid=connection.user.id
            op=msg["op"]
            grants=h.state["permissions"]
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
                    h.tickets={key:v for key,v in h.tickets.items() if v[2] in active}
                    h.state["devices"]={key:d for key,d in h.state["devices"].items()
                                        if d["confirmed"] or d.get("issuer") in active}
                    now=int(time.time())
                    events=[e for e in h.state["events"] if e["at"]>now-2592000][-499:]
                    h.state["events"]=events+[{"at":now,"actor":uid,"operation":"recover"}]
                    return {"ok":True}
                if orphaned:
                    data=h.admin(uid,"read",{}) if grants.get(uid) else {}
                    return dict(data,recovery=True)
            if op=="recover": raise PermissionError
            return h.admin(uid,op,msg["args"])
        try:
            if msg["op"]=="companion" and msg["args"].get("tracker"):
                if msg["args"]["tracker"] not in mobile_entities(connection.user): raise PermissionError
            if msg["op"]=="permissions":
                target=await hass.auth.async_get_user(msg["args"]["user"])
                if not target or not target.is_active or target.system_generated: raise PermissionError
            data=await change(action)
            if data.get("ok") is False: raise ValueError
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
                        device["companionHealth"]={"tracker":{"status":"unavailable"},"sensors":[]}
                        continue
                    sensors=[k for k,group in entities.items() if group==entities[tracker] and
                             k.startswith(("sensor.","binary_sensor."))]
                    device["companionHealth"]=companion_health(tracker,sensors,hass.states.get,
                        device["staleMinutes"],int(time.time()))
            if msg["op"]=="pair":
                raw=json.dumps(data,separators=(",",":"))
                data={"qr":await hass.async_add_executor_job(lambda: segno.make(raw).png_data_uri(scale=5))}
            connection.send_result(msg["id"],data)
        except errors:
            connection.send_error(msg["id"],"invalid_request","Check permissions, settings and expiration.")

    class DeviceView(HomeAssistantView):
        url="/api/kids_phone/sync"
        name="api:kids_phone:sync"
        requires_auth=False  # Per-device proof, never a Home Assistant login.
        async def post(self,request):
            if not request.content_length or request.content_length>8192:
                return web.Response(status=413)
            try:
                body=await request.json()
                reply=await change(lambda h:h.phone(request.headers["X-Device"],
                                  request.headers["X-Device-Proof"],body))
                attach_boundary(reply,hass.states.get)
            except errors:
                return web.Response(status=403)
            return web.json_response(reply,headers={"Cache-Control":"no-store"})

    await hass.http.async_register_static_paths([StaticPathConfig(
        "/kids-phone-assets/panel.js",str(Path(__file__).with_name("panel.js")),False)])
    await panel_custom.async_register_panel(hass,"kids-phone","kids-phone-panel",
        sidebar_title="Kids Phone",sidebar_icon="mdi:cellphone-lock",
        module_url="/kids-phone-assets/panel.js")
    websocket_api.async_register_command(hass,manage)
    hass.http.register_view(DeviceView())
    hass.data["kids_phone"]=household
    return True
