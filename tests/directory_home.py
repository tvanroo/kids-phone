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
            checks=dict.fromkeys(("owner","restricted","otherAdmin","emmInstalled","androidPolicy",
                                  "google","relay","camera","sms","images","notifications","location","precise"), False)
            checks.update(google=True,relay=True)
            await sync(accountChecks=checks)
            setup=dict(device=device,expectedId="",kind="school",action="add",email="sample@example.org",reviewed=True)
            await call("account_setup",denied=True,**setup)
            await call("account_setup",**setup)
            assert "accountSetup" not in await sync(accountChecks=checks)
            info=await sync(accountChecks=checks,accountParent=True,shareAccounts=["example@example.org"])
            assert info["accountsShared"]
            key=info["accountSetup"]["id"]
            command=dict(accountParent=True,accountChecks=checks,accountCommand={"id":key,"step":"open"})
            assert (await sync(**command))["accountOpen"]==key
            assert "accountOpen" not in await sync(**command)
            command["accountCommand"]["step"]="confirmed"
            await sync(**command)
            summary=(await call("read"))["devices"][device]
            assert summary["accountSetup"]["stage"]=="confirmed"
            assert summary["sharedAccounts"]["names"]==["example@example.org"]
            await call("account_setup",device=device,action="cancel",expectedId=key)
            print("PASS account request, parent-only dispatch, snapshot, replay rejection and confirmation")
            person = dict(name="Example", number="+1"+"2025550101", address="Example Street")
            snapshot = await call("read")
            before = snapshot["contactStamp"]
            assert snapshot["contactReports"] == [dict(child="Demo", suffix=device[-6:], receipt="missing")]
            assert "contactReports" not in await call("access", reports=True)
            await call("access", denied=True, reports=True, contactStamp=before)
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
            result = await sync(addressBook=True, status=dict(revision=state["revision"]))
            book = await call("read")

            async def receipt():
                reply = await call("access", reports=True, contactStamp=book["contactStamp"])
                assert "suggestions" not in reply and reply["revision"] == book["revision"]
                row, = reply["contactReports"]
                assert set(row) == {"child", "suffix", "receipt"}
                return row["receipt"]

            assert await receipt() == "pending"
            await sync(status=dict(revision=book["revision"]))
            assert await receipt() == "current"
            print("PASS scoped contact reports distinguish download from acknowledgement")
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
            previous=wire["textPlan"]["periods"][person["number"]]
            for mode in ("2","1"):
                await call("studio",op="assign",child="Demo",rows={"everyday":{"messages":mode}},
                           expectedRevision=(await call("read"))["revision"])
            resumed=await sync(addressBook=True)
            assert resumed["studio"]["policies"]["messages"]["1"]=="receive"
            current=resumed["policy"]["textPlan"]["periods"][person["number"]]
            assert previous!=current
            assert (await sync())["policy"]["textPlan"]["periods"][person["number"]]==current
            print("PASS Everyday Off reset directional SMS history after missed revisions")


if __name__ == "__main__":
    with TemporaryDirectory() as folder:
        asyncio.run(run(Path(folder)))
