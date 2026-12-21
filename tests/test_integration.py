"""Exercise registration using Home Assistant libraries without serving a network port."""
from unittest.mock import AsyncMock, MagicMock, patch

import pytest


@pytest.mark.asyncio
async def test_registration(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from custom_components.kids_phone import async_setup_entry

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock()
    http.async_register_static_paths = AsyncMock()
    auth=MagicMock()
    with patch.object(type(hass), "auth", auth, create=True), \
         patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock) as panel, \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        panel.assert_awaited_once()
        from pathlib import Path
        from hashlib import sha256
        script = http.register_view.call_args_list[0].args[0]
        data = Path("custom_components/kids_phone/panel.js").read_bytes()
        assert panel.await_args.kwargs["module_url"] == "/kids-phone-assets/panel.js?v="+sha256(data).hexdigest()[:16]
        response = await script.get(MagicMock())
        assert response.body == data and response.content_type == "text/javascript"
        assert response.headers["Cache-Control"] == "no-store"
        ws.assert_called_once()
        view = http.register_view.call_args.args[0]
        req = MagicMock(content_length=2, headers={}, json=AsyncMock(return_value={}))
        assert (await view.post(req)).status == 403
        req.content_length = 16384
        assert (await view.post(req)).status == 403
        req.content_length = 16385
        assert (await view.post(req)).status == 413
        manage = ws.call_args.args[1]
        conn = MagicMock()
        conn.user.id = "parent"
        conn.user.is_admin = True
        conn.user.is_owner = True
        auth.async_get_users=AsyncMock(return_value=[conn.user])
        conn.user.system_generated = False
        auth.async_get_user=AsyncMock(return_value=conn.user)

        async def dispatch(op, **args):
            conn.reset_mock()
            await manage.__wrapped__(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            await hass.async_block_till_done()
            assert conn.send_result.called
            return conn.send_result.call_args.args[1]

        assert (await dispatch("claim"))["ok"]
        await dispatch("child", name="Demo", profile="Young Kids")
        pair = await dispatch("pair", child="Demo", hosts=["https://example.org"])
        assert pair["qr"].startswith("data:image/png")
        assert len(hass.data["kids_phone"].tickets) == 1


@pytest.mark.asyncio
async def test_pending_issuer_and_durable_replacement(tmp_path):
    pytest.importorskip("homeassistant")
    import json
    from secrets import token_hex
    from homeassistant.core import HomeAssistant
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import initial, digest, RIGHTS

    hass=HomeAssistant(str(tmp_path))
    http=MagicMock(async_register_static_paths=AsyncMock())
    issuer=MagicMock(is_active=False,system_generated=False)
    auth=MagicMock(async_get_user=AsyncMock(return_value=issuer))
    with patch.object(type(hass),"http",http,create=True), \
         patch.object(type(hass),"auth",auth,create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel",new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass,None)
        view=http.register_view.call_args.args[0]
        home=hass.data["kids_phone"]
        home.state=initial("parent")
        home.admin("parent","child",dict(name="Demo",profile="Young Kids"))
        home.admin("parent","permissions",dict(user="helper",rights=list(RIGHTS)))
        ticket=home.admin("helper","pair",dict(child="Demo",hosts=["https://example.org"]))
        device,key=token_hex(16),token_hex(32)

        async def post(body):
            req=MagicMock(content_length=120,headers={"X-Device":device,"X-Device-Proof":key},
                          json=AsyncMock(return_value=body))
            return await view.post(req)

        assert (await post(ticket)).status==403
        assert not home.state["devices"]
        issuer.is_active=True
        first=json.loads((await post(ticket)).body)["confirmation"]
        renew={"renewConfirmation":True}
        issuer.is_active=False
        assert (await post(renew)).status==403
        conn=MagicMock()
        conn.user.id="parent"
        conn.user.system_generated=False
        auth.async_get_user.side_effect=lambda uid: conn.user if uid=="parent" else issuer
        args=dict(device=device,confirmation=first)
        await ws.call_args.args[1].__wrapped__(hass,conn,dict(id=1,op="confirm",args=args))
        conn.send_error.assert_called_once()
        assert not home.state["devices"][device]["confirmed"]
        issuer.is_active=True
        with patch.object(Store,"async_save",side_effect=OSError):
            assert (await post(renew)).status==503
        assert home.state["devices"][device]["challenge"]==digest(first)
        replacement=json.loads((await post(renew)).body)["confirmation"]
        saved=await Store(hass,1,"kids_phone.household",private=True,read_only=True).async_load()
        assert saved["devices"][device]["challenge"]==digest(replacement)
        assert "confirmation" not in saved["devices"][device]
        assert json.loads((await post({})).body)=={"pending":True}
        wrong=dict(device=device,confirmation="wrong")
        conn.reset_mock()
        await ws.call_args.args[1].__wrapped__(hass,conn,dict(id=2,op="confirm",args=wrong))
        conn.send_error.assert_called_once()
        conn.send_result.assert_not_called()
        for remaining in (1,0):
            conn.reset_mock()
            await ws.call_args.args[1].__wrapped__(hass,conn,dict(
                id=3,op="confirm",args=dict(wrong,reportAttempts=True)))
            conn.send_result.assert_called_once_with(3,{"ok":False,"remaining":remaining})
        assert device not in home.state["devices"]
