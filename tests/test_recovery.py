"""Recovery uses the authenticated HA owner and the current user directory."""
import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import pytest


@pytest.mark.asyncio
async def test_owner_recovery(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import RIGHTS

    def user(uid, owner=False):
        return SimpleNamespace(id=uid, is_admin=True, is_owner=owner, is_active=True,
                               system_generated=False)

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock()
    http.async_register_static_paths = AsyncMock()
    owner, parent, helper = user("owner", True), user("parent"), user("helper")
    directory = [owner, parent, helper]
    auth = MagicMock()
    auth.async_get_user = AsyncMock(side_effect=lambda uid: next((u for u in directory if u.id==uid),None))
    auth.async_get_users = AsyncMock(side_effect=lambda: list(directory))
    with patch.object(type(hass), "http", http, create=True), \
         patch.object(type(hass), "auth", auth, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        manage = ws.call_args.args[1].__wrapped__

        async def dispatch(actor, op, **args):
            conn = MagicMock()
            conn.user = actor
            await manage(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            if conn.send_error.called:
                assert not conn.send_result.called
                assert conn.send_error.call_args.args[1] == "access_denied"
                return None
            return conn.send_result.call_args.args[1]

        assert await dispatch(owner, "recover", confirm=True) is None
        assert await dispatch(parent, "claim") == {"ok": True}
        await dispatch(parent, "child", name="Demo", profile="Young Kids")
        h = hass.data["kids_phone"]
        h.state["permissions"][helper.id] = ["manage"]
        h.state["devices"]["paired"] = {"confirmed": True, "child": "Demo"}
        h.state["devices"]["pending"] = {"confirmed": False, "issuer": parent.id, "expires": 0}
        h.tickets["pending"] = ("Demo", 0, parent.id)
        assert await dispatch(owner, "recover", confirm=True) is None
        parent.is_active = False
        assert await dispatch(owner, "read") == {"recovery": True}
        assert await dispatch(parent, "recover", confirm=True) is None
        assert await dispatch(helper, "recover", confirm=True) is None
        assert await dispatch(user("other"), "read") is None
        assert await dispatch(owner, "recover") is None
        assert await dispatch(owner, "recover", confirm=1) is None
        assert await dispatch(owner, "recover", confirm=True, user=helper.id) is None

        # A stale discovery result must never authorize a new recovery.
        parent.is_active = True
        assert await dispatch(owner, "recover", confirm=True) is None
        directory.remove(parent)
        directory[0] = user("owner", False)
        assert await dispatch(owner, "recover", confirm=True) is None
        directory[0] = owner
        owner.is_active = False
        assert await dispatch(owner, "recover", confirm=True) is None
        owner.is_active = True
        h.state["permissions"][owner.id] = ["unlock"]
        assert (await dispatch(owner, "read"))["recovery"]
        results = await asyncio.gather(*(dispatch(owner, "recover", confirm=True) for _ in range(2)))
        assert results.count({"ok": True}) == 1
        assert results.count(None) == 1
        assert h.state["permissions"] == {owner.id: list(RIGHTS), helper.id: ["manage"]}
        assert set(h.state["children"]) == {"Demo"}
        assert set(h.state["devices"]) == {"paired"}
        assert not h.tickets
        audit = [e for e in h.state["events"] if e["operation"] == "recover"]
        assert len(audit) == 1 and audit[0]["actor"] == owner.id
