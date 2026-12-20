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
    with patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock) as panel, \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        panel.assert_awaited_once()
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
