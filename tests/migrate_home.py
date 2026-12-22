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
    phrase = secrets.token_urlsafe(24)
    _, commands = open_settings(seal(family.state,phrase), phrase)
    return commands


async def run(root):
    # Keep staging imports outside the HA process to exercise the installed package.
    worker = await asyncio.create_subprocess_exec(sys.executable,__file__,"fixture",
                                                  stdout=asyncio.subprocess.PIPE)
    result,_ = await worker.communicate()
    assert worker.returncode==0
    commands = json.loads(result)
    from live_home import COMPONENT, ROOT, instance, integration
    _, archive = await asyncio.to_thread(integration,ROOT)
    with ZipFile(io.BytesIO(archive)) as bundle:
        bundle.extractall(root/COMPONENT)
    async with instance(root) as (_,call,_,_):
        state = await call("read")
        assert not state["children"] and not state["devices"] and not state["family"]
        for op,args in commands:
            if op=="directory":
                args["expectedRevision"]=(await call("read"))["revision"]
            await call(op,**args)
        after = await call("read")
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
