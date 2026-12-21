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


@pytest.mark.asyncio
async def test_pause_service_authority_retries_and_delivery(tmp_path, monkeypatch):
    pytest.importorskip("homeassistant")
    import voluptuous as vol
    from homeassistant.core import HomeAssistant, Context
    from homeassistant.exceptions import HomeAssistantError
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry, pauses
    from custom_components.kids_phone.policy import digest, initial

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock(async_register_static_paths=AsyncMock())
    users = {}
    for name in ("parent", "guardian", "guest"):
        users[name] = MagicMock(id=name, is_owner=False, is_active=True, system_generated=False)
    auth = MagicMock(async_get_user=AsyncMock(side_effect=users.get))
    with patch.object(type(hass), "auth", auth, create=True), \
         patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        home = hass.data["kids_phone"]
        home.state = initial("parent")
        app = "org.example.music"
        for name in ("One", "Two"):
            home.admin("parent", "child", dict(name=name, profile="Young Kids", overrides={"apps":{app:"allow"}}))
        home.state["permissions"].update(guardian=sorted(pauses.RIGHTS), guest=["unlock"])
        revision = home.state["revision"]
        devices = [token_hex(16) for _ in range(2)]
        key = token_hex(32)
        for device, child in zip(devices, ("One", "Two")):
            home.state["devices"][device] = dict(child=child, keyHash=digest(key), confirmed=True)
        view = http.register_view.call_args.args[0]
        clock = [1800000000]
        monkeypatch.setattr(pauses.time, "time", lambda: clock[0])

        async def manage(op="read", actor="parent", denied=False, **args):
            conn = MagicMock(user=users[actor])
            await ws.call_args.args[1].__wrapped__(hass, conn, dict(id=1, op=op, args=args))
            assert conn.send_error.called == denied
            assert conn.send_result.called != denied
            if not denied:
                return conn.send_result.call_args.args[1]

        async def trigger(rule, actor=None, **extra):
            await hass.services.async_call("kids_phone", "pause_apps", {"rule":rule, **extra},
                                           blocking=True, context=Context(user_id=actor))

        async def phone(index=0, **status):
            req = MagicMock(content_length=128, headers={"X-Device":devices[index], "X-Device-Proof":key},
                            json=AsyncMock(return_value={"status":{"revision":revision, **status}}))
            response = await view.post(req)
            assert response.status == 200
            return json.loads(response.body)

        args = dict(child="One", package=app, minutes=15, expectedRevision=revision, expectedId="", expectedUntil=0)
        assert not (await manage())["children"]["One"]["pauseRule"]["id"]
        await manage("pause_rule", "guest", True, **args)
        for changes in ({"package":"com.android.settings"}, {"minutes":True}, {"minutes":61},
                        {"expectedRevision":revision-1}, {"approve":True}, {"package":"org.example.other"}):
            await manage("pause_rule", denied=True, **(args | changes))
        await manage("pause_rule", "guardian", **args)
        assert "pauseRule" not in (await manage(actor="guest"))["children"]["One"]
        rule = (await manage())["children"]["One"]["pauseRule"]["id"]
        with pytest.raises(vol.Invalid):
            await trigger(rule, minutes=60)
        with pytest.raises(HomeAssistantError):
            await trigger(rule, "guest")
        with pytest.raises(HomeAssistantError):
            await trigger(token_hex(16))
        with patch.object(Store, "async_save", side_effect=OSError):
            with pytest.raises(HomeAssistantError):
                await trigger(rule)
        assert "nextPause" not in home.state
        await asyncio.gather(trigger(rule), trigger(rule, "parent"))
        assert sum(e["operation"]=="pause_start" for e in home.state["events"]) == 1
        assert "appPause" not in await phone()
        assert "appPause" not in await phone(1, appPause=True)
        pause = (await phone(appPause=True))["appPause"]
        assert pause["package"] == app and pause["until"] == clock[0]+900
        assert (await manage())["devices"][devices[0]]["pauseStatus"] == "pending"
        clock[0] += 45
        await trigger(rule)
        assert (await phone(appPause=True,activePause=pause["id"]))["appPause"] == pause
        assert (await manage())["devices"][devices[0]]["pauseStatus"] == "reported"
        args["expectedId"] = rule
        await manage("pause_rule", denied=True, **args)
        await manage("pause_stop", denied=True, child="One", expectedId=rule, until=pause["until"]+1)
        await manage("pause_stop", child="One", expectedId=rule, until=pause["until"])
        await trigger(rule)
        assert "appPause" not in await phone(appPause=True)
        await manage("pause_rule", "guardian", **args)
        new = (await manage())["children"]["One"]["pauseRule"]["id"]
        with pytest.raises(HomeAssistantError):
            await trigger(rule)
        await trigger(new)
        assert "appPause" not in await phone(appPause=True)
        clock[0] += 86400
        await trigger(new)
        assert (await phone(appPause=True))["appPause"]["id"] != pause["id"]
        users["guardian"].is_active = False
        assert "appPause" not in await phone(appPause=True)
        with pytest.raises(HomeAssistantError):
            await trigger(new)
        users["guardian"].is_active = True
        await manage("family", numbers=[])
        assert (await manage())["children"]["One"]["pauseRule"]["stale"]
        with pytest.raises(HomeAssistantError):
            await trigger(new)
        await manage("permissions", user="guardian", rights=["unlock"])
        assert not (await manage())["children"]["One"]["pauseRule"]["id"]
