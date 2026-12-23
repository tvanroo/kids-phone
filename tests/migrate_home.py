"""Replay validated synthetic hosted settings into an empty packaged HA household."""
import asyncio
from concurrent.futures import ThreadPoolExecutor
import io
import json
from pathlib import Path
import secrets
import sys
from tempfile import TemporaryDirectory
from zipfile import ZipFile


WEEKLY=[dict(days=[2,4],start="16:10",end="16:45")]


def fixture():
    from hosted.portable import seal
    from custom_components.kids_phone.policy import Household, initial
    family = Household(initial("owner"))
    family.admin("owner","child",dict(name="Demo",profile="Young Kids",
                 overrides={"breaks":WEEKLY,"onlineMinutes":9,"offlineMinutes":4,"end":"20:30","apps":{"org.example.reader":"allow"}}))
    family.admin("owner","directory",dict(action="group",name="Team",expectedRevision=family.state["revision"]))
    family.admin("owner","directory",dict(child="Demo",family=True,expectedRevision=family.state["revision"],
                 action="save",name="Sample",number="+1"+"2025550103"))
    from hosted.studio import change
    home=family.state
    change(home,dict(op="groups",child="Demo",id=home["directory"]["entries"][0]["id"],groups=["Team","Parents"]))
    change(home,dict(op="policy",kind="contacts",item=dict(name="Practice",value=["Team"])))
    change(home,dict(op="period",item=dict(name="Training",days=[1,2],start="15:00",end="17:00",priority=30)))
    period,=home["studio"]["periods"]
    policy=next(k for k,p in home["studio"]["policies"]["contacts"].items() if p["name"]=="Practice")
    change(home,dict(op="assign",child="Demo",rows={"everyday":{"contacts":"1"},
                                                     period:{"contacts":policy,"messages":"1"}}))
    phrase = secrets.token_urlsafe(24)
    return dict(archive=seal(family.state,phrase),phrase=phrase)


def verify_return(payload):
    from hosted.identity import dispatch,initialize
    with TemporaryDirectory() as folder:
        db=Path(folder)/"fresh.sqlite"
        initialize(db)
        now=1800000000
        state,key=dispatch(db,"",dict(op="register",name="destination",phrase=secrets.token_urlsafe(24)),now)
        state,_=dispatch(db,key,dict(op="import",period=state["plan"]["id"],revision=state["revision"],
                                    archive=payload["archive"],archivePhrase=payload["phrase"]),now)
        plan=state["studio"]
        period,=plan["periods"]
        row=plan["assignments"]["Demo"][period]
        assert plan["policies"]["contacts"][row["contacts"]]["value"]==["Team"]
        assert row["messages"]=="1" and state["rules"]["Demo"]["end"]=="20:30"
        assert state["contacts"][0]["memberships"]=={"Demo":["Imported parents","Team"]}
        assert state["children"]["Demo"]["overrides"]["onlineMinutes"]==9 and state["children"]["Demo"]["overrides"]["offlineMinutes"]==4
        assert state["rules"]["Demo"]["breaks"]==WEEKLY
        assert not state["phones"]
        print("PASS encrypted HA download restored to a fresh hosted trial")


async def request_import(hass,ca,port,payload):
    import aiohttp
    import ssl
    tls=await asyncio.to_thread(ssl.create_default_context)
    ca.configure_trust(tls)
    origin=f"https://127.0.0.1:{port}"
    users=await hass.auth.async_get_users()
    owner=next(u for u in users if u.is_owner)
    guest=next(u for u in users if u.name=="Test Guest")
    async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=tls)) as client:
        async def submit(user,status,**options):
            headers={}
            if user:
                refresh=await hass.auth.async_create_refresh_token(user,client_id=origin+"/")
                headers["Authorization"]="Bearer "+hass.auth.async_create_access_token(refresh)
            async with client.post(origin+"/api/kids_phone/import_family",headers=headers,
                                   json={**payload,"confirm":False,**options}) as response:
                assert response.status==status,(status,response.status)
                if status==200:
                    return await response.json()
        await submit(None,401)
        await submit(guest,403,confirm=True)
        await submit(owner,400,confirm=True,phrase=secrets.token_urlsafe(24))
        preview=await submit(owner,200)
        assert preview["children"]==["Demo"] and preview["contacts"]==1
        assert preview["weeklyBreaks"]==1
        assert preview["renamed"]=="Imported parents"
        assert preview==await submit(owner,200,confirm=True)
        await submit(owner,403,confirm=True)

        async def export(user,status,revision):
            refresh=await hass.auth.async_create_refresh_token(user,client_id=origin+"/")
            headers={"Authorization":"Bearer "+hass.auth.async_create_access_token(refresh)}
            async with client.post(origin+"/api/kids_phone/export_family",headers=headers,
                                   json=dict(phrase=secrets.token_urlsafe(24),revision=revision)) as response:
                assert response.status==status
        await export(guest,403,1)
        await export(owner,400,1)


async def run(root):
    # Keep staging imports outside the HA process to exercise the installed package.
    worker = await asyncio.create_subprocess_exec(sys.executable,__file__,"fixture",
                                                  stdout=asyncio.subprocess.PIPE)
    result,_ = await worker.communicate()
    assert worker.returncode==0
    payload = json.loads(result)
    from live_home import COMPONENT, ROOT, instance, integration
    _, archive = await asyncio.to_thread(integration,ROOT)
    with ZipFile(io.BytesIO(archive)) as bundle:
        bundle.extractall(root/COMPONENT)
    async with instance(root) as (hass,call,ca,port):
        assert (await call("read"))["canImportFamily"]
        await request_import(hass,ca,port,payload)
        after=await call("read")
        assert not after.get("canImportFamily") and after["canExportFamily"]
        assert after["directory"]["entries"][0]["memberships"]=={"Demo":["Imported parents","Team"]}
        plan=after["studio"]
        period,=plan["periods"]
        assert plan["periods"][period]["name"]=="Training"
        rows=plan["assignments"]["Demo"]
        assert rows["everyday"]=={"contacts":"1"} and rows[period]["messages"]=="1"
        assert plan["policies"]["contacts"][rows[period]["contacts"]]=={"name":"Practice","value":["Team"]}
        timers=after["children"]["Demo"]["overrides"]
        assert timers["breaks"]==WEEKLY
        assert timers["onlineMinutes"]==9 and timers["offlineMinutes"]==4
        assert after["children"]["Demo"]["overrides"]["end"]=="20:30"
        assert after["children"]["Demo"]["overrides"]["apps"]["org.example.reader"]=="allow"
        assert after["directory"]["entries"][0]["name"]=="Sample"
        assert "Team" in after["directory"]["groups"]
        assert not after["devices"]
        print("PASS portable settings into isolated packaged HA")
    worker=await asyncio.create_subprocess_exec(sys.executable,__file__,"restart",
                                                stdin=asyncio.subprocess.PIPE)
    await worker.communicate(json.dumps([str(root),after]).encode())
    assert worker.returncode==0


async def restart(root,after):
    from live_home import instance
    async with instance(Path(root),claim=False) as (_,call,_,_):
        restored=await call("read")
        for key in ("studio","directory","permissions","children","revision"):
            assert restored[key]==after[key]
        assert not restored.get("canImportFamily") and not restored["devices"]
        print("PASS imported permissions and settings survive an isolated restart")


if __name__=="__main__":
    if sys.argv[1:]==["fixture"]:
        if sys.stdout.isatty():
            raise ValueError("Run the migration test without arguments")
        print(json.dumps(fixture()))
    elif sys.argv[1:]==["verify-return"]:
        verify_return(json.load(sys.stdin))
    elif sys.argv[1:]==["restart"]:
        asyncio.run(restart(*json.load(sys.stdin)))
    else:
        with TemporaryDirectory() as folder:
            with ThreadPoolExecutor(1) as pool:
                pool.submit(asyncio.run,run(Path(folder))).result()
