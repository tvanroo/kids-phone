"""Optional Android to Home Assistant device endpoint test on two disposable AVDs."""
import asyncio
import json
import os
import ssl
import secrets
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

pytestmark = pytest.mark.skipif(os.getenv("KIDS_PHONE_PAIR_TEST") != "1", reason="requires two KidsPair AVDs")


async def adb(port, *args, data=None):
    process = await asyncio.create_subprocess_exec(
        "adb", "-s", f"emulator-{port}", *args, stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
    )
    stdout, _ = await asyncio.wait_for(process.communicate(data), 90)
    if process.returncode:
        raise RuntimeError(f"ADB operation failed on test port {port}")
    return stdout


@pytest.mark.asyncio
async def test_pair(tmp_path):
    import trustme
    from aiohttp import web
    from homeassistant.core import HomeAssistant
    from custom_components.kids_phone import async_setup_entry

    a, b = 5586, 5588
    for port in (a, b):
        assert (await adb(port, "emu", "avd", "name")).splitlines()[0] == b"KidsPair"
        assert (await adb(port, "shell", "getprop", "sys.boot_completed")).strip() == b"1"

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock()
    http.async_register_static_paths = AsyncMock()
    with patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        view = http.register_view.call_args.args[0]
        command = ws.call_args.args[1].__wrapped__
        conn = MagicMock()
        conn.user.id = "parent"
        conn.user.is_admin = True

        async def admin(op, **args):
            conn.reset_mock()
            await command(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            assert conn.send_result.called
            return conn.send_result.call_args.args[1]

        ca = trustme.CA()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ca.issue_cert("127.0.0.1").configure_cert(context)
        app = web.Application()
        app.router.add_post(view.url, view.post)
        runner = web.AppRunner(app, access_log=None)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0, ssl_context=context)
        await site.start()
        target = f"tcp:{runner.addresses[0][1]}"
        forwarded = []
        run = secrets.token_hex(8)

        async def step(port, op, **values):
            payload = json.dumps(dict(run=run, ca=ca.cert_pem.bytes().decode(), **values)).encode()
            await adb(port, "exec-in", "run-as org.kidsphone.agent sh -c 'umask 077; mkdir -p files && cat > files/pair-test'", data=payload)
            result = await adb(port, "shell", "am", "instrument", "-w", "-e", "class",
                               "org.kidsphone.agent.PairingTest", "-e", "pairStep", op,
                               "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
            if b"OK (1 test)" not in result:
                import re
                locations = re.findall(rb"PairingTest.kt:[0-9]+|[a-zA-Z.]+Exception|[a-zA-Z.]+Error", result)
                raise RuntimeError(f"Pair step {op} failed {locations[:2]}")

        async def code(child):
            qr = await admin("pair", child=child, hosts=["https://127.0.0.1:18463"])
            return qr["qr"].split(",", 1)[1]

        try:
            for port in (a,b):
                await adb(port, "reverse", "--no-rebind", "tcp:18463", target)
                forwarded.append(port)
            await admin("claim")
            await admin("family", numbers=["+1"+"2025550100"])
            await admin("child", name="A", profile="Young Kids")
            await admin("child", name="B", profile="Young Kids", overrides={"weekday": 20})
            first = await code("A")
            await step(a, "pair", png=first)
            await step(b, "replay", png=first)
            await step(b, "pair", png=await code("B"))
            devices = {dev["child"]: uid for uid,dev in (await admin("read"))["devices"].items()}
            assert set(devices) == {"A","B"}
            for uid in devices.values():
                await admin("confirm", device=uid, suffix=uid[-8:])
            await step(a, "sync", expected=60)
            hass.states.async_set("zone.test","0",{"latitude":0,"longitude":0,"radius":125})
            await admin("profile", name="Young Kids", settings={"weekday": 40, "zones":["zone.test"],
                                                                "school":{"zone":"zone.test"}})
            await step(a, "sync", expected=40)
            await step(b, "sync", expected=20)
            await step(a, "request")
            rid, = (await admin("read"))["requests"]
            await admin("decision", id=rid, approve=True, minutes=1)
            await step(a, "accept")
            await admin("revoke", device=devices["A"])
            await step(a, "revoked")
            await step(b, "sync", expected=20)
        finally:
            await runner.cleanup()
            for port in forwarded:
                await adb(port, "reverse", "--remove", "tcp:18463")
