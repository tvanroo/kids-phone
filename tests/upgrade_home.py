"""Offline component upgrade and rollback rehearsal using only synthetic household data."""
import asyncio
import io
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

from live_home import instance, integration, ROOT
from live_home import COMPONENT

BASELINE = "a1b41ee989c16b0ea0535f3be1b7d553eaf7d243"


def install_baseline(root):
    # Read the pinned baseline's own manifest. New component files may not exist there.
    paths=subprocess.check_output(["git","--no-replace-objects","ls-tree","-r","--name-only",
                                   BASELINE,"--",COMPONENT.as_posix()],cwd=ROOT,text=True).splitlines()
    assert (COMPONENT/"manifest.json").as_posix() in paths
    for relative in paths:
        path=Path(relative)
        assert path.is_relative_to(COMPONENT) and ".." not in path.parts
        content=subprocess.check_output(["git","--no-replace-objects","show",f"{BASELINE}:{path.as_posix()}"],cwd=ROOT)
        destination=root/path
        destination.parent.mkdir(exist_ok=True,parents=True)
        destination.write_bytes(content)


def install_current(root):
    _, archive=integration(ROOT)
    with ZipFile(io.BytesIO(archive)) as package:
        package.extractall(root/COMPONENT)


async def exercise(root, phase):
    # Historical versions allowed any administrator to claim the integration.
    # Bootstrap only the synthetic owner here. The current first-claim test runs in live_home.
    async with instance(root,claim=False) as (hass,call,_,_):
        if phase=="baseline":
            await call("claim")
        music="com.apple.android.music"
        if phase=="baseline":
            await call("child",name="Test",profile="Young Kids",overrides={"weekday":26,"explicitFilter":False,"apps":{music:"hide"}})
            await call("family",numbers=["+1"+"2025550100"])
        data=await call("read")
        assert data["children"]["Test"]["overrides"]["weekday"]==26
        assert data["children"]["Test"]["overrides"]["apps"]=={music:"hide"}
        old=phase in ("baseline","restore")
        assert ("explicitFilter" in data["profiles"]["Young Kids"])==old
        assert ("explicitFilter" in data["children"]["Test"]["overrides"])==old
        stored=hass.data["kids_phone"].state
        assert ("explicitFilter" in stored["profiles"]["Young Kids"])==(phase!="restart")
        assert ("explicitFilter" in stored["children"]["Test"]["overrides"])==(phase!="restart")
        assert len(data["family"])==1
        assert data["profiles"]["Young Kids"]["weekday"]==(43 if phase=="restart" else 60)
        if phase=="upgrade":
            assert data["studio"]["assignments"]=={}
            await call("profile",name="Young Kids",settings={"weekday":43})
            await call("studio",op="assign",expectedRevision=(await call("read"))["revision"],
                       child="Test",rows={"everyday":{"messages":"1","settings":"0"}})
        if phase=="restart":
            assert data["studio"]["assignments"]=={"Test":{"everyday":{"messages":"1","settings":"0"}}}
        if phase=="restore":
            assert "studio" not in stored
        if phase in ("restart","upgrade"):
            assert len(hass.data["kids_phone"].state["approvalPeriods"]["Test"])==1
        if phase in ("baseline","restore"):
            assert "approvalPeriods" not in hass.data["kids_phone"].state
    print("PASS",phase,flush=True)


def rehearse(root):
    config=root/"isolated"
    config.mkdir()
    def launch(phase):
        subprocess.run([sys.executable,__file__,str(config),phase],check=True,timeout=120)
    (config/".upgrade-fixture").touch()
    install_baseline(config)
    launch("baseline")
    # The servers never run simultaneously. Keep the authentication store in place.
    store=config/".storage"/"kids_phone.household"
    (root/"before").write_bytes(store.read_bytes())
    (config/COMPONENT).rename(root/"old-component")
    install_current(config)
    launch("upgrade")
    launch("restart")
    (config/COMPONENT).rename(root/"new-component")
    (root/"old-component").rename(config/COMPONENT)
    store.rename(root/"after")
    (root/"before").rename(store)
    launch("restore")


if __name__=="__main__":
    if len(sys.argv)==1:
        with tempfile.TemporaryDirectory() as tmp:
            rehearse(Path(tmp))
    else:
        target=Path(sys.argv[1])
        if not (target/".upgrade-fixture").exists(): raise ValueError("Test directory required")
        asyncio.run(exercise(target,sys.argv[2]))
