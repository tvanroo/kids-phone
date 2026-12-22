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


def fixture():
    from hosted.portable import open_settings, seal
    from custom_components.kids_phone.policy import Household, initial
    family = Household(initial("owner"))
    family.admin("owner","child",dict(name="Demo",profile="Young Kids",
                 overrides={"end":"20:30","apps":{"org.example.reader":"allow"}}))
    family.admin("owner","directory",dict(action="group",name="Team",expectedRevision=family.state["revision"]))
    family.admin("owner","directory",dict(child="Demo",family=True,expectedRevision=family.state["revision"],
                 action="save",name="Sample",number="+1"+"2025550103"))
    from hosted.studio import change
    home=family.state
    change(home,dict(op="groups",child="Demo",id=home["directory"]["entries"][0]["id"],groups=["Team"]))
    change(home,dict(op="policy",kind="contacts",item=dict(name="Practice",value=["Team"])))
    change(home,dict(op="period",item=dict(name="Training",days=[1,2],start="15:00",end="17:00",priority=30)))
    period,=home["studio"]["periods"]
    policy=next(k for k,p in home["studio"]["policies"]["contacts"].items() if p["name"]=="Practice")
    change(home,dict(op="assign",child="Demo",rows={"everyday":{"contacts":"1"},
                                                     period:{"contacts":policy,"messages":"1"}}))
    phrase = secrets.token_urlsafe(24)
    restored, commands = open_settings(seal(family.state,phrase), phrase)
    return commands,restored["directory"]["entries"],restored["studio"]


async def replay(call, fixture):
    commands,entries,plan=fixture
    state=await call("read")
    assert not state["children"] and not state["devices"] and not state["family"]
    assert not state["directory"]["entries"] and not state["studio"]["periods"]
    for op,args in commands:
        if op=="directory":
            args["expectedRevision"]=state["revision"]
        await call(op,**args)
        state=await call("read")

    async def update(**args):
        nonlocal state
        await call("studio",expectedRevision=state["revision"],**args)
        state=await call("read")

    # Contact, policy and period IDs are local to the receiving household.
    ids={(e["child"],e["number"]):e["id"] for e in state["directory"]["entries"]}
    for entry in entries:
        for child,groups in entry["memberships"].items():
            await update(op="groups",child=child,id=ids[entry["child"],entry["number"]],groups=groups)
    policies={}
    for kind,items in plan["policies"].items():
        for key,item in items.items():
            previous=state["studio"]["policies"][kind]
            if key in previous:
                assert previous[key]==item  # This rehearsal uses unchanged defaults.
                policies[kind,key]=key
            else:
                await update(op="policy",kind=kind,item=item)
                new,=state["studio"]["policies"][kind].keys()-previous.keys()
                policies[kind,key]=new
    periods={"everyday":"everyday"}
    for key,item in plan["periods"].items():
        previous=state["studio"]["periods"]
        await update(op="period",item=item)
        new,=state["studio"]["periods"].keys()-previous.keys()
        periods[key]=new
    for child,rows in plan["assignments"].items():
        await update(op="assign",child=child,rows={
            periods[key]:{kind:policies[kind,ref] for kind,ref in row.items()}
            for key,row in rows.items()})
    return state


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
    async with instance(root) as (_,call,_,_):
        after=await replay(call,payload)
        assert after["directory"]["entries"][0]["memberships"]=={"Demo":["Team"]}
        plan=after["studio"]
        period,=plan["periods"]
        assert plan["periods"][period]["name"]=="Training"
        rows=plan["assignments"]["Demo"]
        assert rows["everyday"]=={"contacts":"1"} and rows[period]["messages"]=="1"
        assert plan["policies"]["contacts"][rows[period]["contacts"]]=={"name":"Practice","value":["Team"]}
        assert after["children"]["Demo"]["overrides"]["end"]=="20:30"
        assert after["children"]["Demo"]["overrides"]["apps"]["org.example.reader"]=="allow"
        assert after["directory"]["entries"][0]["name"]=="Sample"
        assert "Team" in after["directory"]["groups"]
        assert not after["devices"]
        print("PASS portable settings into isolated packaged HA")


if __name__=="__main__":
    if sys.argv[1:]==["fixture"]:
        print(json.dumps(fixture()))
    else:
        with TemporaryDirectory() as folder:
            with ThreadPoolExecutor(1) as pool:
                pool.submit(asyncio.run,run(Path(folder))).result()
