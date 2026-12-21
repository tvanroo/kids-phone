"""Restore an earlier synthetic household while two phones keep their newer state."""
import asyncio
from io import BytesIO
import json
import multiprocessing
import os
from pathlib import Path
import re
import secrets
import ssl
import tempfile
from zipfile import ZipFile

import aiohttp
from homeassistant.exceptions import HomeAssistantError

from households import issue_ticket
from live_home import COMPONENT, ROOT, instance, integration


def synthetic_household(*, core=False):
    return {"keys": {secrets.token_hex(16): secrets.token_hex(32) for _ in range(2)},
            "rules": {}, "core": core}


def saved_identity(root):
    """Read the persisted owner and entry without exposing auth records to the caller."""
    auth = json.loads((root / ".storage" / "auth").read_bytes())["data"]
    entries = json.loads((root / ".storage" / "core.config_entries").read_bytes())["data"]
    owners = [u["id"] for u in auth["users"] if u["is_owner"]]
    kids = [e["entry_id"] for e in entries["entries"] if e["domain"] == "kids_phone"]
    return (owners[0], kids[0]) if len(owners) == len(kids) == 1 else None


async def await_saved_identity(root, expected):
    # New accounts and config entries use delayed writes. Never assume that a
    # successful in-memory setup means both records are ready to be archived.
    async with asyncio.timeout(30):
        while True:
            try:
                if await asyncio.to_thread(saved_identity, root) == expected:
                    return
            except FileNotFoundError:
                pass
            await asyncio.sleep(0.2)


async def core_backup(hass, snapshot, password):
    """Use only the synthetic server's local Home Assistant Core backup agent."""
    from homeassistant.components.backup import async_get_manager
    from homeassistant.components.backup.manager import IncorrectPasswordError
    from homeassistant.setup import async_setup_component

    assert await async_setup_component(hass, "backup", {})
    await hass.async_block_till_done()
    manager = async_get_manager(hass)
    assert "kids_phone" in manager.platforms
    agent, = manager.local_backup_agents
    marker = Path(hass.config.path("kids_phone_backup_hold"))
    if snapshot:
        await manager.async_create_backup(
            agent_ids=[agent], include_addons=None, include_all_addons=False,
            include_database=False, include_folders=None, include_homeassistant=True,
            name="Synthetic household", password=password)
        assert not await asyncio.to_thread(marker.exists), "Backup marker left on source"
        return

    backups, errors = await manager.async_get_backups()
    assert not errors
    backup_id, = backups
    assert backups[backup_id].agents[agent].protected == (password is not None)
    # Let the worker exit normally. The parent runs Core's startup extraction
    # only in a separate, newly created directory before starting the next worker.
    requests = []
    async def restart(call):
        requests.append(call.service)
    hass.services.async_register("homeassistant", "restart", restart)
    async def restore(value):
        await manager.async_restore_backup(
            backup_id, agent_id=agent, password=value, restore_addons=None,
            restore_database=False, restore_folders=None, restore_homeassistant=True)

    if password is not None:
        instruction = Path(hass.config.path(".HA_RESTORE"))
        store = Path(hass.config.path(".storage", "kids_phone.household"))
        before = await asyncio.to_thread(store.read_bytes)
        for invalid in (None, secrets.token_urlsafe(32)):
            try:
                await restore(invalid)
            except IncorrectPasswordError:
                pass
            else:
                raise AssertionError("Unexpected restore authorization")
            assert not requests and not await asyncio.to_thread(instruction.exists)
            assert await asyncio.to_thread(store.read_bytes) == before
        print("PASS missing and incorrect passwords left live household unchanged", flush=True)
    await restore(password)
    assert requests == ["restart"]


def extract_core_backup(source, password):
    from homeassistant.backup_restore import restore_backup

    instruction = source / ".HA_RESTORE"
    request = json.loads(instruction.read_bytes())
    archive = Path(request["path"])
    if (not archive.is_file() or archive.is_symlink() or
            archive.resolve().parent != source.resolve() / "backups" or
            request["remove_after_restore"] or request["password"] != password or
            not request["restore_homeassistant"] or request["restore_database"]):
        raise RuntimeError("Expected local synthetic configuration backup")
    # Core clears the destination. Never accept an existing directory or a supplied path.
    fresh = Path(tempfile.mkdtemp(dir=source.parent))
    instruction.rename(fresh / instruction.name)
    assert restore_backup(str(fresh))
    assert not (fresh / instruction.name).exists()
    assert (fresh / "kids_phone_backup_hold").is_file(), "Backup omitted recovery marker"
    assert json.loads((fresh / ".HA_RESTORE_RESULT").read_bytes())["success"] is True
    return fresh


async def exercise(root, phase, fixture):
    async with instance(root) as (hass, admin, ca, port):
        owner = next(u for u in await hass.auth.async_get_users() if u.is_owner)
        entry, = hass.config_entries.async_entries("kids_phone")
        if phase == "snapshot":
            fixture["identity"] = (owner.id, entry.entry_id)
        else:
            assert owner.id == fixture["identity"][0], "Household owner changed"
            assert entry.entry_id == fixture["identity"][1], "Integration entry changed"
        origin = f"https://127.0.0.1:{port}"
        trust = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        trust.load_verify_locations(cadata=ca.cert_pem.bytes().decode())
        first, second = fixture["keys"]
        rules = fixture["rules"]
        status = {"revision": fixture.get("newer", 0), "timeReward": True, "appPause": True}

        async def trigger(service, denied=False):
            try:
                await hass.services.async_call("kids_phone", service, {"rule": rules[service]}, blocking=True)
            except HomeAssistantError:
                if not denied:
                    raise
            else:
                assert not denied, "A restored automation could still run"

        async with aiohttp.ClientSession(connector=aiohttp.TCPConnector(ssl=trust)) as client:
            async def phone(device, **body):
                headers = {"X-Device": device, "X-Device-Proof": fixture["keys"][device]}
                async with client.post(origin + "/api/kids_phone/sync", headers=headers,
                                       json={"status": status, **body}, allow_redirects=False) as reply:
                    assert reply.status == 200
                    return await reply.json()

            if phase == "snapshot":
                await admin("child", name="Demo", profile="Young Kids", overrides={"weekday": 26})
                await admin("family", numbers=["+1" + "2025550100"])
                guest = next(u for u in await hass.auth.async_get_users() if u.name == "Test Guest")
                await admin("permissions", user=guest.id, rights=["manage", "unlock"])
                data = await admin("read")
                revision = fixture["revision"] = status["revision"] = data["revision"]
                for device in (first, second):
                    ticket = await issue_ticket(admin, origin)
                    reply = await phone(device, ticket=ticket)
                    await admin("confirm", device=device, confirmation=reply["confirmation"])
                    fixture["periods"] = (await phone(device))["policy"]["approvalPeriods"]
                args = dict(child="Demo", expectedId="", expectedRevision=revision)
                await admin("reward_arm", device=first, minutes=5, **args)
                await admin("pause_rule", package="*", minutes=5, expectedUntil=0, **args)
                await admin("switch_arm", target="Teens", expectedAutomatic=False, **args)
                data = (await admin("read"))["children"]["Demo"]
                rules.update(grant_reward=data["rewardRule"]["id"], pause_apps=data["pauseRule"]["id"],
                             activate_profile=data["switchRule"]["id"])
                # Include a previously granted parent session in the old backup.
                request = fixture["request"] = secrets.token_hex(16)
                assert (await phone(first, kind="unlock", request=request))["decision"]["state"] == "pending"
                await admin("decision", id=request, approve=True, minutes=1)
                if fixture["core"]:
                    await await_saved_identity(root, fixture["identity"])
                    await core_backup(hass, True, fixture["password"])
                return

            if phase == "advance":
                status["revision"] = fixture["revision"]
                for service in rules:
                    await trigger(service)
                reply = await phone(first, kind="unlock", request=fixture["request"])
                assert reply["decision"]["state"] == "approved"
                assert "timeReward" in reply and "appPause" in reply
                review = (await admin("read"))["children"]["Demo"]["switchRule"]
                await admin("switch_approve", child="Demo", expectedId=review["id"],
                            reviewId=review["reviewId"], expectedRevision=status["revision"])
                await admin("revoke", device=second)
                await admin("family", numbers=[])
                await admin("family", numbers=["+1" + "2025550100"])
                latest = (await phone(first))["policy"]
                assert latest["approvalPeriods"] != fixture["periods"]
                fixture["latestPeriods"] = latest["approvalPeriods"]
                fixture["newer"] = latest["revision"]
                assert fixture["newer"] >= fixture["revision"] + 3
                if fixture["core"]:
                    await core_backup(hass, False, fixture["password"])
                return

            for service in rules:
                await trigger(service, denied=True)
            held = {"restoreHold": True}
            assert await phone(second) == held
            if phase in ("hold", "resume"):
                data = await admin("read")
                assert set(data) == {"restoreHold", "accessStamp"}
                hold = data["restoreHold"]
                assert hold["revision"] == fixture["revision"] and hold["phones"] == 2
                assert hold["children"]["Demo"]["profile"] == "Young Kids"
                assert hold["marker"] == (phase == "hold" and not fixture["core"])
                assert await phone(first, request=fixture["request"], kind="unlock") == held
                await admin("family", numbers=[], owner_denied=True)
                await admin("claim", owner_denied=True)
                args = dict(session=hold["session"], expectedRevision=hold["revision"], confirm=True)
                await admin("restore_resume", denied=True, **args)
                if phase == "hold":
                    if fixture["core"]:
                        await admin("restore_resume", owner_denied=True, **dict(args, confirm=False))
                    else:
                        await admin("restore_resume", owner_denied=True, **args)
                    fixture["holdSession"] = hold["session"]
                    return
                assert hold["session"] == fixture["holdSession"]
                await admin("restore_resume", **args)
                await admin("restore_resume", owner_denied=True, **args)
                assert await phone(first) == held
                challenge = await phone(first, restoreCode=True)
                assert set(challenge) == {"restoreHold", "confirmation"} and challenge["restoreHold"]
                code = challenge["confirmation"]
                assert re.fullmatch("[a-f0-9]{8}", code)
                data = await admin("read")
                assert set(data["restorePhones"]) == {first, second} and not data["devices"]
                assert data["restorePhones"][first]["revision"] == fixture["newer"]
                args = dict(device=first, expectedRevision=data["revision"])
                wrong = ("0" if code[0] != "0" else "1") + code[1:]
                assert (await admin("restore_confirm", **args, code=wrong))["ok"] is False
                await admin("restore_confirm", denied=True, **args, code=code)
                assert (await admin("restore_confirm", **args, code=code))["ok"]
                await admin("restore_confirm", owner_denied=True, **args, code=code)
                assert await phone(second) == held
                for service in rules:
                    await trigger(service, denied=True)

            data = await admin("read")
            assert set(data["permissions"]) == {owner.id}
            assert not data["requests"] and set(data["devices"]) == {first}
            assert set(data["restorePhones"]) == {second}
            assert all(not data["children"]["Demo"][key]["id"]
                       for key in ("switchRule", "pauseRule", "rewardRule"))
            reply = await phone(first)
            assert all(k not in reply for k in ("timeReward", "appPause", "decision", "apkApproval",
                                                "platformApproval", "timeGrant", "contactGrant"))
            policy = reply["policy"]
            assert policy["weekday"] == 26 and policy["weekend"] == 90
            assert policy["revision"] > fixture["newer"]
            periods = policy["approvalPeriods"]
            assert periods.keys() == fixture["periods"].keys() and periods
            assert periods not in (fixture["periods"], fixture["latestPeriods"])
            if phase == "resume":
                fixture["restored"] = policy
            else:
                assert policy == fixture["restored"]


def worker(pipe, root, phase):
    with pipe:
        fixture = pipe.recv()
        asyncio.run(exercise(root, phase, fixture))
        pipe.send(fixture)


def rehearse(directory, *, browser_review=None):
    root = directory / "isolated"
    root.mkdir()
    _, archive = integration(ROOT)
    if "KIDS_PHONE_ZIP" in os.environ:
        assert Path(os.environ["KIDS_PHONE_ZIP"]).read_bytes() == archive
    with ZipFile(BytesIO(archive)) as bundle:
        bundle.extractall(root / COMPONENT)
    mode = os.getenv("KIDS_PHONE_CORE_BACKUP", "0")
    if mode not in {"0", "1", "encrypted"}:
        raise ValueError("Expected backup mode 0, 1 or encrypted")
    fixture = synthetic_household(core=mode != "0")
    fixture["password"] = secrets.token_urlsafe(32) if mode == "encrypted" else None

    def launch(phase):
        nonlocal fixture
        # Keep synthetic phone proofs out of arguments, logs and backup files.
        ctx = multiprocessing.get_context("spawn")
        parent, child = ctx.Pipe()
        process = ctx.Process(target=worker, args=(child, root, phase))
        process.start()
        child.close()
        try:
            with parent:
                parent.send(fixture)
                if not parent.poll(120):
                    raise TimeoutError("Isolated restore phase timed out")
                fixture = parent.recv()
        finally:
            process.join(15)
            if process.is_alive():
                process.terminate()
                process.join()
        assert process.exitcode == 0
        print("PASS isolated restore", phase, flush=True)

    store = root / ".storage" / "kids_phone.household"
    launch("snapshot")
    backup = store.read_bytes()
    launch("advance")
    assert store.read_bytes() != backup
    if fixture["core"]:
        root = extract_core_backup(root, fixture.pop("password"))
        assert (root / ".storage" / store.name).read_bytes() == backup
        assert saved_identity(root) == fixture["identity"], "Missing restored owner or integration"
        with ZipFile(BytesIO(archive)) as bundle:
            for name in bundle.namelist():
                assert (root / COMPONENT / name).read_bytes() == bundle.read(name)
        print("PASS Core configuration archive restored in fresh directory", flush=True)
    else:
        store.write_bytes(backup)
    marker = root / "kids_phone_restore"
    if not fixture["core"]:
        marker.touch()
    if browser_review is not None:
        asyncio.run(browser_review(root, fixture))
        return
    launch("hold")
    if fixture["core"]:
        assert not marker.exists() and not (root / "kids_phone_backup_hold").exists()
    else:
        marker.rename(directory / "consumed-marker")
    launch("resume")
    launch("restart")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as temp:
        rehearse(Path(temp))
