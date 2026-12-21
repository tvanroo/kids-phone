"""Read a real local Home Assistant state through the isolated connector, no live accounts."""
import asyncio
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import secrets
import ssl
from tempfile import TemporaryDirectory
from threading import Thread
import time

import aiohttp
import trustme
from homeassistant import bootstrap
from homeassistant.runner import RuntimeConfig

from hosted.identity import dispatch
from hosted.link import refresh
from hosted.preview import serve


async def exercise(root, server, ca):
    (root/"configuration.yaml").write_text("homeassistant:\n  name: Staging\n")
    hass = await bootstrap.async_setup_hass(RuntimeConfig(str(root),skip_pip=True))
    assert hass and not hass.config.safe_mode
    await hass.async_start()
    try:
        now = int(time.time())
        def command(op,key="",**args):
            return dispatch(server.db,key,dict(op=op,**args),now)
        _,owner = await asyncio.to_thread(command,"register",name="demo",phrase=secrets.token_urlsafe(24))
        response,_ = await asyncio.to_thread(command,"link",owner)
        context = await asyncio.to_thread(ssl.create_default_context)
        ca.configure_trust(context)
        async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=context)) as client:
            async def read(code):
                return await refresh(hass,client,server.origin,code)
            async def denied(code):
                try:
                    await read(code)
                except ValueError:
                    assert hass.states.get("sensor.kids_phone_hosted_requests").state=="unavailable"
                    return
                raise AssertionError("Old grant accepted")
            code = response["linkCode"]
            second = await read(code)
            state = hass.states.get("sensor.kids_phone_hosted_requests")
            assert state.state=="0" and set(state.attributes)=={"paired","current"}
            await denied(code)
            third = await read(second)
            await asyncio.to_thread(command,"unlink",owner)
            await denied(third)
            print("PASS isolated HA aggregate health, replay rejection and immediate unlink")
    finally:
        await hass.async_stop(force=True)


if __name__ == "__main__":
    ca = trustme.CA()
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ca.issue_cert("127.0.0.1").configure_cert(tls)
    with TemporaryDirectory() as folder:
        root = Path(folder)
        with serve(root/"demo.sqlite",tls=tls) as server:
            Thread(target=server.serve_forever,daemon=True).start()
            try:
                with ThreadPoolExecutor(1) as pool:
                    pool.submit(asyncio.run,exercise(root,server,ca)).result()
            finally:
                server.shutdown()
