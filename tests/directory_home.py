"""Run the packaged integration on loopback with a synthetic paired client."""
import asyncio
import io
import hashlib
import json
from pathlib import Path
import secrets
import ssl
from tempfile import TemporaryDirectory
from unittest.mock import patch
from zipfile import ZipFile

import aiohttp
import segno

from live_home import COMPONENT, ROOT, instance, integration


async def run(root):
    _, archive = await asyncio.to_thread(integration, ROOT)
    with ZipFile(io.BytesIO(archive)) as bundle:
        bundle.extractall(root / COMPONENT)
    async with instance(root) as (_, call, ca, port):
        await call("child", name="Demo", profile="Young Kids")
        await call("directory", action="country", country="GB", expectedRevision=(await call("read"))["revision"])
        assert (await call("read"))["directory"]["country"] == "GB"
        origin = f"https://127.0.0.1:{port}"
        with patch.object(segno, "make", wraps=segno.make) as encoder:
            await call("pair", child="Demo", hosts=[origin])
        ticket = json.loads(encoder.call_args.args[0])["ticket"]
        tls = await asyncio.to_thread(ssl.create_default_context)
        ca.configure_trust(tls)
        device = secrets.token_hex(16)
        headers = {"X-Device": device, "X-Device-Proof": secrets.token_hex(32)}
        async with aiohttp.ClientSession(headers=headers, connector=aiohttp.TCPConnector(ssl=tls)) as client:
            script = await asyncio.to_thread((root / COMPONENT / "panel.js").read_bytes)
            version = hashlib.sha256(script).hexdigest()[:16]
            async with client.get(origin+"/kids-phone-assets/panel.js?v="+version) as response:
                assert response.status == 200 and response.headers["Cache-Control"] == "no-store"
                assert await response.read() == script
            async def sync(**body):
                async with client.post(origin+"/api/kids_phone/sync", json=body) as response:
                    assert response.status == 200
                    return await response.json()
            await call("confirm", device=device, confirmation=(await sync(ticket=ticket))["confirmation"])
            person = dict(name="Example", number="+1"+"2025550101", address="Example Street")
            before = (await call("read"))["contactStamp"]
            assert "suggestions" not in await call("access", contactStamp=before)
            result = await sync(addressBook=True, suggestContact=person)
            live = await call("access", contactStamp=before)
            assert list(live["suggestions"].values()) == [dict(person, child="Demo")]
            await call("access", denied=True, contactStamp=before)
            wait = asyncio.create_task(sync(contactWait=result["contactStamp"]))
            await asyncio.sleep(0.1)
            assert not wait.done()
            assert result["contactCountry"] == "GB"
            assert result["addressBook"] == [dict(person, pending=True)]
            assert not result["policy"]["numbers"]
            state = await call("read")
            rid, = state["suggestions"]
            change = dict(child="Demo", action="save", request=rid, family=False,
                          expectedRevision=state["revision"], groups=["Friends"], **person)
            await call("directory", denied=True, **change)
            await call("directory", **change)
            assert await asyncio.wait_for(wait, 3) == {"changed": True}
            assert await sync(contactWait=result["contactStamp"]) == {"changed": True}
            assert (await call("access", contactStamp=live["contactStamp"]))["suggestions"] == {}
            result = await sync(addressBook=True)
            assert result["addressBook"] == [person]
            assert result["policy"]["numbers"] == [person["number"]]
            rule = dict(name="Everyday", days="daily", zone="", start="", end="",
                        send=dict(numbers=[], groups=[]), receive=dict(groups=["Friends"], numbers=[]))
            await call("text_plan", child="Demo", rules=[rule], expectedRevision=result["policy"]["revision"])
            wire = (await sync(addressBook=True))["policy"]
            assert not wire["numbers"]
            assert wire["textPlan"]["members"][person["number"]] == ["Friends"]
            assert wire["textPlan"]["rules"] == [rule]
            print("PASS loopback request, access check, approval and rule sync")


if __name__ == "__main__":
    with TemporaryDirectory() as folder:
        asyncio.run(run(Path(folder)))
