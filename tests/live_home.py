"""Start a disposable real Home Assistant server with no production configuration."""
import asyncio
import json
import subprocess
import sys
from pathlib import Path
import io
import os
from zipfile import ZipFile
import socket
import ssl
import tempfile
from contextlib import asynccontextmanager

import aiohttp
import trustme
from homeassistant import bootstrap
from homeassistant.runner import RuntimeConfig

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"scripts"))
from package_preview import integration, ROOT, COMPONENT, FILES
sys.path.pop(0)
# The package being tested must come from the disposable server, never the checkout.
sys.path[:]=[p for p in sys.path if Path(p).resolve()!=ROOT]


@asynccontextmanager
async def instance(root,claim=True,with_reminder=False,installer=None):
    with socket.socket() as sock:
        sock.bind(("127.0.0.1",0))
        port=sock.getsockname()[1]
    ca=trustme.CA()
    cert=ca.issue_cert("127.0.0.1")
    cert.cert_chain_pems[0].write_to_path(root/"test.crt")
    cert.private_key_pem.write_to_path(root/"test.key")
    (root/"configuration.yaml").write_text(
        f"homeassistant:\n  internal_url: https://127.0.0.1:{port}\nfrontend:\nconfig:\nhttp:\n  server_host: 127.0.0.1\n  server_port: {port}\n"
        f"  ssl_certificate: {root}/test.crt\n  ssl_key: {root}/test.key\n"
    )
    if with_reminder:
        import yaml
        guide=await asyncio.to_thread((ROOT/"docs"/"automation.md").read_text)
        example=yaml.safe_load(guide.split("```yaml",1)[1].split("```",1)[0])
        assert example["initial_state"] is False
        examples=[example]
        if (root/".pause-test").exists():
            bedtime=yaml.safe_load(guide.split("```yaml",2)[2].split("```",1)[0])
            assert bedtime["initial_state"] is False
            bedtime["actions"][0]["data"]["rule"]=(root/".pause-test").read_text()
            examples.append(bedtime)
            # Older installations may still have this action after the dashboard retired it.
            examples.append({
                "alias":"Kids Phone shared time reward","initial_state":False,"mode":"single",
                "triggers":[{"trigger":"time","at":"16:00:00"}],
                "actions":[{"action":"kids_phone.grant_reward","data":{"rule":(root/".reward-test").read_text()}}],
            })
            switch=yaml.safe_load(guide.split("```yaml",3)[3].split("```",1)[0])
            assert switch["initial_state"] is False
            switch["actions"][0]["data"]["rule"]=(root/".switch-test").read_text()
            examples.append(switch)
        with (root/"configuration.yaml").open("a") as config:
            config.write(yaml.safe_dump({"automation":examples}))
    tls=ssl.create_default_context()
    ca.configure_trust(tls)
    print("Stage boot",flush=True)
    hass=await bootstrap.async_setup_hass(RuntimeConfig(str(root),skip_pip=True))
    assert hass and not hass.config.safe_mode
    try:
        await hass.async_start()
        await hass.async_block_till_done()
        if installer is not None:
            await installer(hass,root)
        print("Stage config flow",flush=True)
        if not hass.config_entries.async_entries("kids_phone"):
            flow=await hass.config_entries.flow.async_init("kids_phone",context={"source":"user"})
            assert flow["type"]=="form"
            result=await hass.config_entries.flow.async_configure(flow["flow_id"],{})
            assert result["type"]=="create_entry"
        await hass.async_block_till_done()
        assert "kids_phone" in hass.data
        for name in ("custom_components.kids_phone","custom_components.kids_phone.policy"):
            assert Path(sys.modules[name].__file__).resolve().parent == (root/COMPONENT).resolve()
        origin=f"https://127.0.0.1:{port}"
        users=await hass.auth.async_get_users()
        parent=next((u for u in users if u.is_owner),None) or await hass.auth.async_create_user("Test Parent")
        helper=await hass.auth.async_create_user("Test Guest")
        async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=tls)) as client:
            print("Stage HTTP",flush=True)
            async with client.get(origin+"/kids-phone-assets/panel.js") as response:
                assert response.status==200 and "kids-phone-panel" in await response.text()
            async with client.post(origin+"/api/kids_phone/sync",json={}) as response:
                assert response.status==403
            async def connect(user):
                refresh=await hass.auth.async_create_refresh_token(user,client_id=origin+"/")
                ws=await client.ws_connect(origin+"/api/websocket")
                assert (await ws.receive_json())["type"]=="auth_required"
                await ws.send_json(dict(type="auth",access_token=hass.auth.async_create_access_token(refresh)))
                assert (await ws.receive_json())["type"]=="auth_ok"
                return ws
            ws=await connect(parent)
            guest=await connect(helper)
            count=0
            async def call(op, /, *, denied=False, as_guest=False, owner_denied=False, race=False, expected_error=None, **args):
                nonlocal count
                count+=1
                request_id=count
                channel=guest if denied or as_guest else ws
                await channel.send_json(dict(id=request_id,type="kids_phone/manage",op=op,args=args))
                result=await channel.receive_json(timeout=10)
                assert result["id"]==request_id
                if expected_error:
                    assert not result["success"] and result["error"]["code"]==expected_error
                    return
                if race:
                    if not result["success"]:
                        assert result["error"]["code"]=="invalid_request"
                    return result["success"]
                assert result["success"]!=(denied or owner_denied)
                return result.get("result")
            print("Stage WebSocket",flush=True)
            await call("read",denied=True)
            if claim and (await call("read")).get("setup"):
                from homeassistant.auth.const import GROUP_ID_ADMIN
                other = await hass.auth.async_create_user("Test administrator",group_ids=[GROUP_ID_ADMIN])
                assert other.is_admin and not other.is_owner
                admin_ws=await connect(other)
                async def denied_admin(op,index):
                    await admin_ws.send_json(dict(id=index,type="kids_phone/manage",op=op,args={}))
                    reply=await admin_ws.receive_json(timeout=10)
                    assert not reply["success"] and reply["error"]["code"]=="access_denied"
                try:
                    await denied_admin("claim",1)
                    await call("claim")
                    await denied_admin("read",2)
                    print("PASS non-owner administrator denied initial claim and household read",flush=True)
                finally:
                    await admin_ws.close()
            await call("read",denied=True)
            try:
                yield hass,call,ca,port
            finally:
                await guest.close()
                await ws.close()
    finally:
        await hass.async_stop()


async def reminder(hass):
    """Run the documented reminder with synthetic events in this isolated instance."""
    from homeassistant.core import callback
    from homeassistant.helpers.dispatcher import async_dispatcher_connect
    from homeassistant.components.persistent_notification import SIGNAL_PERSISTENT_NOTIFICATIONS_UPDATED

    entity,=hass.states.async_entity_ids("automation")
    assert hass.states.get(entity).state=="off"
    reminders=[]
    @callback
    def received(change, notifications):
        if "kids_phone_review" in notifications:
            reminders.append(notifications["kids_phone_review"]["message"])
    remove=async_dispatcher_connect(hass,SIGNAL_PERSISTENT_NOTIFICATIONS_UPDATED,received)
    try:
        hass.bus.async_fire("kids_phone_request_pending",{"kind":"time"})
        await hass.async_block_till_done()
        assert reminders==[]
        await hass.services.async_call("automation","turn_on",{"entity_id":entity},blocking=True)
        hass.bus.async_fire("kids_phone_request_pending",{"kind":"time"})
        await hass.async_block_till_done()
        assert reminders==["Open Kids Phone to review pending requests."]
    finally:
        remove()
    print("PASS documented request reminder",flush=True)


async def race_reviews(hass, call, root):
    # Two sessions submit their pre-restart reviews against the same revision.
    helper=next(u for u in reversed(await hass.auth.async_get_users()) if u.name=="Test Guest")
    snapshot=await call("read")
    await call("permissions",user=helper.id,rights=snapshot["rights"])
    guardian=await call("read",as_guest=True)
    assert set(guardian["rights"])==set(snapshot["rights"])
    reviews=json.loads(await asyncio.to_thread((root/".reviews").read_text))
    revision=snapshot["revision"]
    for name,args in reviews.items():
        rule=snapshot["children"][name]["switchRule"]
        assert rule==guardian["children"][name]["switchRule"]
        assert rule["state"]=="pending" and rule["impact"]["switches"]==1
        assert args["reviewId"]==rule["reviewId"] and args["expectedRevision"]==revision
    results=await asyncio.gather(*(
        call("switch_approve",as_guest=name=="Sibling",race=True,**args)
        for name,args in reviews.items()))
    assert sum(results)==1
    after=await call("read")
    assert after["revision"]==revision+1
    for name,won in zip(reviews,results,strict=True):
        child=after["children"][name]
        assert child["profile"]==("Teens" if won else "Young Kids")
        assert child["switchRule"]["state"]==("applied" if won else "stale")
        await call("switch_approve",owner_denied=True,**reviews[name])
    assert after["children"]["Third"]["profile"]=="Young Kids"
    assert (await call("read"))["revision"]==revision+1
    await asyncio.to_thread((root/".winner").write_text,
                            next(name for name,won in zip(reviews,results,strict=True) if won))
    print("PASS two parents racing three-child household switches after restart, one commit",flush=True)


async def verify_winner(call, root):
    reviews=json.loads(await asyncio.to_thread((root/".reviews").read_text))
    winner=await asyncio.to_thread((root/".winner").read_text)
    state=await call("read")
    assert state["revision"]==reviews[winner]["expectedRevision"]+1
    for name,args in reviews.items():
        child=state["children"][name]
        assert child["profile"]==("Teens" if winner==name else "Young Kids")
        assert child["switchRule"]["state"]==("applied" if winner==name else "stale")
        await call("switch_approve",owner_denied=True,**args)
    assert state["children"]["Third"]["profile"]=="Young Kids"
    after=await call("read")
    assert after["revision"]==state["revision"]
    assert sum(event["operation"]=="switch_apply" for event in after["events"])==1
    print("PASS committed switch survived restart and rejected both old reviews",flush=True)


async def run(root,second=False,android=False,restoring=False,phase=None):
    if not second:
        _, archive = await asyncio.to_thread(integration,ROOT)
        if os.environ.get("KIDS_PHONE_ZIP"):
            actual=Path(os.environ["KIDS_PHONE_ZIP"]).read_bytes()
            if actual!=archive: raise ValueError("Unexpected integration archive")
            archive=actual
        with ZipFile(io.BytesIO(archive)) as bundle:
            bundle.extractall(root/"custom_components"/"kids_phone")
    async with instance(root,with_reminder=not android) as (hass,call,ca,port):
        if phase=="verify":
            return await verify_winner(call,root)
        if phase=="race":
            return await race_reviews(hass,call,root)
        if android:
            run_id=await asyncio.to_thread((root/".android-pair-test").read_text)
            await exercise(hass,call,ca,port,run_id,second,restoring)
        elif not second:
            await reminder(hass)
            for name in ("Test","Sibling","Third"):
                await call("child",name=name,profile="Young Kids")
            import secrets
            import segno
            from unittest.mock import patch
            make=segno.make
            tickets=[]
            def encode(payload,*args,**kwargs):
                tickets.append(json.loads(payload)["ticket"])
                return make(payload,*args,**kwargs)
            origin=f"https://127.0.0.1:{port}"
            with patch.object(segno,"make",encode):
                qr=await call("pair",child="Test",hosts=[origin])
            tls=await asyncio.to_thread(ssl.create_default_context)
            ca.configure_trust(tls)
            device=secrets.token_hex(16)
            headers={"X-Device":device,"X-Device-Proof":secrets.token_hex(32)}
            async with aiohttp.ClientSession(headers=headers,connector=aiohttp.TCPConnector(ssl=tls)) as client:
                endpoint=origin+"/api/kids_phone/sync"
                async with client.post(endpoint,json={"ticket":tickets[0]}) as response:
                    proof=(await response.json())["confirmation"]
                await call("confirm",device=device,confirmation=proof)
                revision=(await call("read"))["revision"]
                async with client.post(endpoint,json={"status":{"revision":revision,"timeReward":True}}) as response:
                    assert response.status==200
            await call("reward_arm",child="Test",device=device,minutes=5,expectedId="",expectedRevision=revision)
            reward=(await call("read"))["children"]["Test"]["rewardRule"]
            await asyncio.to_thread((root/".reward-test").write_text,reward["id"])
            assert qr["qr"].startswith("data:image/png")
            state=await call("read")
            await call("pause_rule",child="Test",package="*",minutes=15,expectedId="",
                       expectedUntil=0,expectedRevision=state["revision"])
            rule=(await call("read"))["children"]["Test"]["pauseRule"]
            assert rule["id"] and not rule["until"]
            await asyncio.to_thread((root/".pause-test").write_text,rule["id"])
            await call("switch_arm",child="Test",target="Teens",expectedRevision=revision,
                       expectedId="",expectedAutomatic=False)
            switch=(await call("read"))["children"]["Test"]["switchRule"]
            await asyncio.to_thread((root/".switch-test").write_text,switch["id"])
        else:
            entity="automation.kids_phone_bedtime_pause"
            assert hass.states.get(entity).state=="off"
            for _ in range(2):
                await hass.services.async_call("automation","trigger",{"entity_id":entity},blocking=True)
                await hass.async_block_till_done()
            state=await call("read")
            assert state["children"]["Test"]["pauseRule"]["until"]>0
            assert sum(e["operation"]=="pause_start" for e in state["events"])==1
            reward_entity="automation.kids_phone_shared_time_reward"
            assert hass.states.get(reward_entity).state=="off"
            for _ in range(2):
                await hass.services.async_call("automation","trigger",{"entity_id":reward_entity},blocking=True)
                await hass.async_block_till_done()
            state=await call("read")
            assert state["children"]["Test"]["rewardRule"]["until"]>0
            assert sum(e["operation"]=="reward_start" for e in state["events"])==1
            entity="automation.kids_phone_low_battery_profile"
            assert hass.states.get(entity).state=="off"
            sensor="sensor.example_battery_level"
            hass.states.async_set(sensor,"75")
            await hass.services.async_call("automation","turn_on",{"entity_id":entity},blocking=True)
            await hass.async_block_till_done()
            for level in ("14","50","12"):
                hass.states.async_set(sensor,level)
                await hass.async_block_till_done()
            state=await call("read")
            switch=state["children"]["Test"]["switchRule"]
            assert switch["state"]=="pending" and switch["target"]=="Teens"
            assert sum(e["operation"]=="switch_trigger" for e in state["events"])==1
            await call("switch_arm",child="Sibling",target="Teens",expectedRevision=state["revision"],
                       expectedId="",expectedAutomatic=False)
            sibling=(await call("read"))["children"]["Sibling"]["switchRule"]
            await hass.services.async_call("kids_phone","activate_profile",{"rule":sibling["id"]},blocking=True)
            state=await call("read")
            reviews={}
            for name in ("Test","Sibling"):
                rule=state["children"][name]["switchRule"]
                reviews[name]=dict(child=name,expectedId=rule["id"],reviewId=rule["reviewId"],
                                   expectedRevision=state["revision"])
            await asyncio.to_thread((root/".reviews").write_text,json.dumps(reviews))
            print("PASS low battery crossings request one protected switch after restart",flush=True)
            print("PASS documented single-use reward after restart",flush=True)
            print("PASS documented bedtime automation and duplicate suppression after restart",flush=True)
        if not android: assert (await call("read"))["children"]["Test"]["profile"]=="Young Kids"
    print("PASS live Home Assistant",flush=True)


if __name__=="__main__":
    if len(sys.argv)==1:
        with tempfile.TemporaryDirectory() as tmp:
            for mode in ("setup","restart","race","verify"):
                subprocess.run([sys.executable,__file__,tmp,mode],check=True,timeout=90)
    else:
        if len(sys.argv)!=3 or sys.argv[2] not in {"android","android-resume","android-restore","setup","restart","race","verify"}:
            raise ValueError("Run without arguments")
        target=Path(sys.argv[1]).resolve()
        android=sys.argv[2] in {"android","android-resume","android-restore"}
        second=sys.argv[2] in {"verify","race","restart","android-resume","android-restore"}
        marker=target/(".android-pair-test" if android else ".kids-phone-test")
        if second:
            if not marker.is_file(): raise ValueError("Unknown test directory")
        else:
            if any(target.iterdir()): raise ValueError("Use only a fresh temporary directory")
            import secrets
            marker.write_text(secrets.token_hex(8) if android else "")
        if android:
            from test_pairing import exercise
        asyncio.run(run(target,second,android,sys.argv[2]=="android-restore",sys.argv[2]))
