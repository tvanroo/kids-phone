"""Opt-in public-repository installation through the HACS integration client."""
import asyncio
import hashlib
from io import BytesIO
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

import aiohttp
from homeassistant.const import __version__ as HA_VERSION
from live_home import COMPONENT, ROOT, instance, integration

REPO="tvanroo/kids-phone"
HACS_SHA256="97be6b824a4f38e683728cc6dd72367f6b8bad0a43428b1b3b987a3087adf413"


async def install(hass,root):
    from aiogithubapi import GitHub, GitHubAPI
    import custom_components.hacs
    from awesomeversion import AwesomeVersion
    from custom_components.hacs.base import HacsBase
    from custom_components.hacs.enums import HacsCategory

    assert Path(custom_components.hacs.__file__).resolve().parent==root/"custom_components"/"hacs"
    target=root/COMPONENT
    if target.exists():
        raise ValueError("Expected a clean Home Assistant configuration")
    client=HacsBase()
    client.hass=hass
    client.core.config_path=hass.config.path()
    client.core.ha_version=AwesomeVersion(HA_VERSION)
    client.version=AwesomeVersion("2.0.5")
    async with aiohttp.ClientSession() as session:
        client.session=session
        client.github=GitHub(None,session,headers={"User-Agent":"HACS/2.0.5"})
        client.githubapi=GitHubAPI(token=None,session=session,client_name="HACS/2.0.5")
        print("Stage HACS registration",flush=True)
        await client.async_register_repository(REPO,HacsCategory.INTEGRATION)
        repo=client.repositories.get_by_full_name(REPO)
        assert repo and repo.data.domain=="kids_phone"
        assert Path(repo.localpath).resolve()==target.resolve()
        ref=os.environ.get("KIDS_PHONE_HACS_REF","main")
        if ref!="main":
            head=await asyncio.to_thread(subprocess.check_output,
                ["git","rev-parse","HEAD"],cwd=ROOT,text=True)
            if ref!=head.strip():
                raise ValueError("Use main or the full commit of the current checkout")
        print("Stage HACS download",ref,flush=True)
        await repo.async_download_repository(ref=ref)
        assert repo.data.installed
    _,archive=await asyncio.to_thread(integration,ROOT)
    def verify():
        candidate = Path(os.environ["KIDS_PHONE_ZIP"]).read_bytes() if os.environ.get("KIDS_PHONE_ZIP") else archive
        if candidate != archive:
            raise ValueError("Candidate integration archive differs from this checkout")
        with ZipFile(BytesIO(candidate)) as expected:
            files={p.relative_to(target).as_posix() for p in target.rglob("*")
                   if p.is_file() and "__pycache__" not in p.parts}
            assert files==set(expected.namelist())
            for name in files:
                assert (target/name).read_bytes()==expected.read(name)
    await asyncio.to_thread(verify)
    print("PASS HACS installed files",flush=True)


async def exercise(root,first):
    async with instance(root,installer=install if first else None) as (hass,call,_,_):
        if first:
            await call("child",name="Demo",profile="Young Kids",overrides={"weekday":37})
            await call("studio",op="assign",expectedRevision=(await call("read"))["revision"],
                       child="Demo",rows={"everyday":{"settings":"0","messages":"1"}})
        data=await call("read")
        assert data["studio"]["assignments"]["Demo"]["everyday"]=={"settings":"0","messages":"1"}
        assert data["children"]["Demo"]["overrides"]["weekday"]==37
        assert len(hass.config_entries.async_entries("kids_phone"))==1
    print("PASS HACS installation and active household" if first else "PASS restart and retained child",flush=True)


def rehearse():
    archive=Path(os.environ["HACS_TEST_ZIP"]).read_bytes()
    if hashlib.sha256(archive).hexdigest()!=HACS_SHA256:
        raise ValueError("Expected the reviewed HACS 2.0.5 release archive")
    with tempfile.TemporaryDirectory() as directory:
        root=Path(directory).resolve()
        with ZipFile(BytesIO(archive)) as package:
            package.extractall(root/"custom_components"/"hacs")
        (root/".hacs-test").touch()
        for phase in ("install","restart"):
            subprocess.run([sys.executable,__file__,str(root),phase],check=True,timeout=240)


if __name__=="__main__":
    if not __debug__:
        raise RuntimeError("Enable Python assertions for this test")
    if len(sys.argv)==1:
        rehearse()
    elif len(sys.argv)==3 and sys.argv[2] in ("install","restart"):
        target=Path(sys.argv[1]).resolve()
        if not (target/".hacs-test").is_file():
            raise ValueError("Expected isolated HACS test directory")
        asyncio.run(exercise(target,sys.argv[2]=="install"))
    else:
        raise ValueError("Run without arguments")
