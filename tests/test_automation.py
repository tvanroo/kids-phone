"""Synthetic Home Assistant bus, household storage and request delivery."""
import asyncio
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest


@pytest.mark.asyncio
async def test_pending_request_events(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant, callback
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import digest

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock()
    http.async_register_static_paths = AsyncMock()
    auth=MagicMock()
    with patch.object(type(hass), "auth", auth, create=True), \
         patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws, \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()):
        assert await async_setup_entry(hass, None)
        manage = ws.call_args.args[1].__wrapped__
        view = http.register_view.call_args.args[0]

        async def admin(op, user="parent", **args):
            conn = MagicMock()
            conn.user.id = user
            conn.user.is_admin = user == "parent"
            conn.user.is_owner = False
            conn.user.is_active = True
            conn.user.system_generated = False
            auth.async_get_user=AsyncMock(return_value=conn.user)
            await manage(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            if conn.send_error.called:
                assert not conn.send_result.called
                return None
            return conn.send_result.call_args.args[1]

        await admin("claim")
        await admin("child", name="Demo", profile="Young Kids")
        home = hass.data["kids_phone"]
        home.state["permissions"]["helper"] = ["unlock"]
        home.state["permissions"]["manager"] = ["manage"]
        device, key = token_hex(16), token_hex(32)
        home.state["devices"][device] = dict(child="Demo", keyHash=digest(key), confirmed=True)
        events = []

        @callback
        def received(event):
            events.append(dict(event.data))

        hass.bus.async_listen("kids_phone_request_pending", received)

        async def sync(kind, request_id, proof=key):
            req = MagicMock(content_length=120, headers={"X-Device": device, "X-Device-Proof": proof},
                            json=AsyncMock(return_value=dict(kind=kind, request=request_id)))
            status = (await view.post(req)).status
            await hass.async_block_till_done()
            return status

        first = token_hex(16)
        assert not (await admin("read"))["requestEvents"]
        assert await sync("time", first) == 200
        assert events == []
        for user in ["helper", "manager", "outsider"]:
            assert await admin("request_events", user=user, enabled=True) is None
        assert await admin("request_events", enabled=1) is None
        assert await admin("request_events", enabled=True, approve=True) is None
        assert await admin("request_events", enabled=True) == {"ok": True}
        assert (await admin("read"))["requestEvents"]
        assert await sync("time", first) == 200
        assert events == []

        pending = token_hex(16)
        assert await sync("unlock", pending, token_hex(32)) == 403
        with patch.object(Store, "async_save", side_effect=OSError("simulated save failure")):
            assert await sync("unlock", pending) == 503
        with patch.object(Store, "async_save", return_value=None):
            assert await sync("unlock", pending) == 503
        assert pending not in home.state["requests"]
        assert events == []
        assert await asyncio.gather(sync("unlock", pending), sync("unlock", pending)) == [200, 200]
        assert events == [{"kind": "unlock"}]
        assert home.state["requests"][pending]["state"] == "pending"
        await admin("decision", id=pending, approve=False)
        assert await sync("unlock", pending) == 200
        assert len(events) == 1

        # Emulate pruning a previous request after loading persisted state.
        home.state = json.loads(json.dumps(home.state))
        home.state["requests"].pop(pending)
        assert await sync("unlock", pending) == 200
        assert len(events) == 1
        home.state["requests"].pop(first)
        second = token_hex(16)
        assert await sync("time", second) == 200
        assert events == [{"kind": "unlock"}, {"kind": "time"}]
        assert await admin("request_events", enabled=False) == {"ok": True}
        home.state["requests"].pop(pending)
        assert await sync("unlock", token_hex(16)) == 200
        assert len(events) == 2
        assert home.state["events"][-1]["operation"] == "request_events_off"
