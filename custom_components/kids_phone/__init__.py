"""Kids Phone. Preview for isolated households."""
import asyncio
from copy import deepcopy
import json
from pathlib import Path

async def async_setup_entry(hass, entry):
    import segno
    import voluptuous as vol
    from aiohttp import web
    from homeassistant.components import panel_custom, websocket_api
    from homeassistant.components.http import StaticPathConfig, HomeAssistantView
    from homeassistant.helpers.storage import Store
    from .policy import Household, initial, attach_boundary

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
        def action(h):
            if h.state is None:
                if not connection.user.is_admin: raise PermissionError
                if msg["op"]=="read": return {"setup":True}
                if msg["op"]!="claim": raise PermissionError
                h.state=initial(connection.user.id)
                return {"ok":True}
            return h.admin(connection.user.id,msg["op"],msg["args"])
        try:
            if msg["op"]=="permissions":
                target=await hass.auth.async_get_user(msg["args"]["user"])
                if not target or not target.is_active or target.system_generated: raise PermissionError
            data=await change(action)
            if data.get("ok") is False: raise ValueError
            if msg["op"]=="read" and "location" in data.get("rights",[]):
                data["availableZones"]=sorted(hass.states.async_entity_ids("zone"))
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
