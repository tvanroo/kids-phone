"""A package submission burns one grant after a durable save and directory recheck."""
import asyncio
import json
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest


@pytest.mark.asyncio
async def test_apk_claim(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import initial, digest

    hass=HomeAssistant(str(tmp_path))
    http=MagicMock()
    http.async_register_static_paths=AsyncMock()
    user=MagicMock(is_active=True,system_generated=False)
    auth=MagicMock(async_get_user=AsyncMock(return_value=user))
    with patch.object(type(hass),"http",http,create=True), \
         patch.object(type(hass),"auth",auth,create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel",new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command"):
        assert await async_setup_entry(hass,None)
        view=http.register_view.call_args.args[0]
        home=hass.data["kids_phone"]
        home.state=initial("parent")
        name="org.example.reader"
        home.admin("parent","child",dict(name="Demo",profile="Young Kids",overrides={"apps":{name:"hide"}}))
        device,key=token_hex(16),token_hex(32)
        home.state["devices"][device]=dict(child="Demo",keyHash=digest(key),confirmed=True)

        def approve():
            home.admin("parent","apk_approval",dict(device=device,package=name,version=1,
                sha256=token_hex(32),signer=token_hex(32),expectedRevision=home.state["revision"]))
            return home.state["devices"][device]["apkApproval"]["id"]

        async def sync(claim,proof=key):
            req=MagicMock(content_length=120,headers={"X-Device":device,"X-Device-Proof":proof},
                          json=AsyncMock(return_value={"apkClaim":claim}))
            return await view.post(req)

        grant=approve()
        assert (await sync(grant,token_hex(32))).status==403
        assert "apkClaimed" not in json.loads((await sync(token_hex(16))).body)
        with patch.object(Store,"async_save",side_effect=OSError):
            assert (await sync(grant)).status==503
        assert home.state["devices"][device]["apkApproval"]["id"]==grant
        replies=await asyncio.gather(sync(grant),sync(grant))
        assert sum(json.loads(r.body).get("apkClaimed")==grant for r in replies)==1
        assert "apkApproval" not in home.state["devices"][device]
        assert "apkClaimed" not in json.loads((await sync(grant)).body)
        second=approve()
        user.is_active=False
        result=json.loads((await sync(second)).body)
        assert "apkClaimed" not in result and "apkApproval" not in result
        assert "apkApproval" not in home.state["devices"][device]
