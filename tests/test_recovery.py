"""Recovery uses the authenticated HA owner and the current user directory."""
import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import pytest


@pytest.mark.asyncio
async def test_owner_recovery(tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import RIGHTS

    def user(uid, owner=False):
        return SimpleNamespace(id=uid, permissions=MagicMock(), is_admin=True, is_owner=owner, is_active=True,
                               system_generated=False)

    hass = HomeAssistant(str(tmp_path))
    http = MagicMock()
    http.async_register_static_paths = AsyncMock()
    owner, parent, helper = user("owner", True), user("parent"), user("helper")
    directory = [owner, parent, helper]
    auth = MagicMock()
    auth.async_get_user = AsyncMock(side_effect=lambda uid: next((u for u in directory if u.id==uid),None))
    auth.async_get_users = AsyncMock(side_effect=lambda: list(directory))
    with patch.object(type(hass), "http", http, create=True), \
         patch.object(type(hass), "auth", auth, create=True), \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        manage = ws.call_args.args[1].__wrapped__

        async def dispatch(actor, op, **args):
            conn = MagicMock()
            conn.user = actor
            await manage(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            if conn.send_error.called:
                assert not conn.send_result.called
                assert conn.send_error.call_args.args[1] == "access_denied"
                return None
            return conn.send_result.call_args.args[1]

        assert await dispatch(owner, "recover", confirm=True) is None
        assert await dispatch(parent, "claim") is None
        assert await dispatch(owner, "claim") == {"ok": True}
        await dispatch(owner, "permissions", user=parent.id, rights=list(RIGHTS))
        assert await dispatch(parent,"permissions",user=owner.id,rights=[]) is None
        # Simulate a legacy household set up by another full parent.
        home = hass.data["kids_phone"]
        home.state["permissions"].pop(owner.id)
        home.state.pop("ownerGrant")
        assert set((await dispatch(owner,"read"))["rights"])==set(RIGHTS)
        assert await dispatch(helper,"read") is None
        owner.is_owner=False
        assert await dispatch(owner,"access") is None
        assert await dispatch(owner,"read") is None
        await dispatch(parent,"read")
        assert owner.id not in home.state["permissions"]
        owner.is_owner=True
        await dispatch(parent, "child", name="Demo", profile="Young Kids")
        h = hass.data["kids_phone"]
        h.state["permissions"][helper.id] = ["manage"]
        h.state["devices"]["paired"] = {"confirmed": True, "child": "Demo"}
        h.state["devices"]["pending"] = {"confirmed": False, "issuer": parent.id, "expires": 0}
        h.tickets["pending"] = ("Demo", 0, parent.id)
        assert await dispatch(owner, "recover", confirm=True) is None
        parent.is_active = False
        assert await dispatch(owner, "read") == {"recovery": True}
        assert await dispatch(parent, "recover", confirm=True) is None
        assert await dispatch(helper, "recover", confirm=True) is None
        assert await dispatch(user("other"), "read") is None
        assert await dispatch(owner, "recover") is None
        assert await dispatch(owner, "recover", confirm=1) is None
        assert await dispatch(owner, "recover", confirm=True, user=helper.id) is None

        # A stale discovery result must never authorize a new recovery.
        parent.is_active = True
        assert await dispatch(owner, "recover", confirm=True) is None
        directory.remove(parent)
        directory[0] = user("owner", False)
        assert await dispatch(owner, "recover", confirm=True) is None
        directory[0] = owner
        owner.is_active = False
        assert await dispatch(owner, "recover", confirm=True) is None
        owner.is_active = True
        h.state["permissions"][owner.id] = ["unlock"]
        assert (await dispatch(owner, "read"))["recovery"]
        results = await asyncio.gather(*(dispatch(owner, "recover", confirm=True) for _ in range(2)))
        assert results.count({"ok": True}) == 1
        assert results.count(None) == 1
        assert h.state["permissions"] == {owner.id: list(RIGHTS), helper.id: ["manage"]}
        assert set(h.state["children"]) == {"Demo"}
        assert set(h.state["devices"]) == {"paired"}
        assert not h.tickets
        audit = [e for e in h.state["events"] if e["operation"] == "recover"]
        assert len(audit) == 1 and audit[0]["actor"] == owner.id


@pytest.mark.asyncio
async def test_restore_codes_are_scoped_and_expire_permanently(tmp_path, monkeypatch):
    pytest.importorskip("homeassistant")
    from secrets import token_hex
    from homeassistant.core import HomeAssistant
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry, restore
    from custom_components.kids_phone.policy import Household, digest, initial

    hass = HomeAssistant(str(tmp_path))
    owner = SimpleNamespace(id="owner", is_owner=True, is_active=True, system_generated=False)
    admin = SimpleNamespace(id="admin", is_owner=False, is_active=True, system_generated=False)
    users = {user.id:user for user in (owner,admin)}
    previous = Household(initial(admin.id))
    previous.admin(admin.id,"child",dict(name="Demo",profile="Young Kids"))
    device, proof = token_hex(16), token_hex(32)
    previous.state["profiles"]["Young Kids"]["explicitFilter"] = True
    previous.state["children"]["Demo"]["overrides"]["explicitFilter"] = False
    previous.state["devices"][device] = dict(confirmed=True,child="Demo",keyHash=digest(proof))
    await Store(hass,1,"kids_phone.household",private=True).async_save(previous.state)
    marker = tmp_path/"kids_phone_restore"
    marker.touch()
    http = MagicMock(async_register_static_paths=AsyncMock())
    auth = MagicMock(async_get_user=AsyncMock(side_effect=users.get),async_get_users=AsyncMock(return_value=list(users.values())))
    with patch.object(type(hass),"auth",auth,create=True), \
         patch.object(type(hass),"http",http,create=True), \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()), \
         patch("homeassistant.components.panel_custom.async_register_panel",new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass,None)
        home = hass.data["kids_phone"]
        clock = [1800000000]
        monkeypatch.setattr(restore.time,"time",lambda: clock[0])

        async def dispatch(op="read", actor=owner, denied=False, **args):
            conn=MagicMock(user=actor)
            await ws.call_args.args[1].__wrapped__(hass,conn,dict(id=1,op=op,args=args))
            assert conn.send_error.called == denied
            if not denied:
                return conn.send_result.call_args.args[1]

        await dispatch(actor=admin,denied=True)
        held=await dispatch()
        assert await dispatch("access")=={"accessStamp":held["accessStamp"]}
        marker.rename(tmp_path/"used")
        info=held["restoreHold"]
        assert "explicitFilter" not in info["profiles"]["Young Kids"]
        assert "explicitFilter" not in info["children"]["Demo"]["overrides"]
        resume=dict(session=info["session"],expectedRevision=info["revision"],confirm=True)
        await dispatch("restore_resume",denied=True,**(resume|{"confirm":1}))
        await dispatch("restore_resume",denied=True,**(resume|{"session":token_hex(16)}))
        with patch.object(Store,"async_save",side_effect=OSError):
            await dispatch("restore_resume",denied=True,**resume)
        assert home.phone(device,proof,{})=={"restoreHold":True}
        await dispatch("restore_resume",**resume)
        args=dict(device=device,expectedRevision=home.state["revision"])
        request={"restoreCode":True,"status":{"revision":30}}
        def issue():
            return home.phone(device,proof,request)["confirmation"]
        with pytest.raises(ValueError):
            home.phone(device,token_hex(32),request)
        with pytest.raises(ValueError):
            home.phone(device,proof,{"restoreCode":True,"status":{"revision":True}})
        first=issue()
        assert digest(first) not in str(await dispatch())
        clock[0]+=180
        await dispatch("restore_confirm",denied=True,code=first,**args)
        clock[0]-=30
        await dispatch("restore_confirm",denied=True,code=first,**args)
        second=issue()
        clock[0]-=1
        assert (await dispatch())["restorePhones"][device]["expires"]==0
        clock[0]+=1
        await dispatch("restore_confirm",denied=True,code=second,**args)
        for remaining in (2,1,0):
            code=issue()
            wrong=("0" if code[0]!="0" else "1")+code[1:]
            assert (await dispatch("restore_confirm",code=wrong,**args))["remaining"]==remaining
        with pytest.raises(ValueError):
            issue()
        await dispatch("restore_confirm",denied=True,code=code,**args)
        clock[0]+=181
        code=issue()
        await dispatch("family",numbers=[])
        args["expectedRevision"]+=1
        assert (await dispatch())["restorePhones"][device]["expires"]==0
        await dispatch("restore_confirm",denied=True,code=code,**args)
        code=issue()
        with patch.object(Store,"async_save",side_effect=OSError):
            await dispatch("restore_confirm",denied=True,code=code,**args)
        assert not home.state["devices"]
        await dispatch("restore_discard",actor=admin,denied=True,confirm=True,**args)
        await dispatch("restore_discard",denied=True,confirm=1,**args)
        await dispatch("restore_discard",confirm=True,**args)
        await dispatch("restore_confirm",denied=True,code=code,**args)
        with pytest.raises(KeyError):
            home.phone(device,proof,{})


@pytest.mark.asyncio
async def test_backup_marker_ownership(tmp_path):
    from custom_components.kids_phone import backup, restore

    hass = SimpleNamespace(config=SimpleNamespace(path=tmp_path.joinpath), data={},
                           async_add_executor_job=asyncio.to_thread)
    marker = tmp_path / "kids_phone_backup_hold"
    await backup.async_pre_backup(hass)
    await backup.async_post_backup(hass)
    assert not marker.exists()

    # A failed or incomplete setup can leave only a persisted store.
    (tmp_path / ".storage").mkdir()
    (tmp_path / ".storage" / "kids_phone.household").touch()
    await backup.async_pre_backup(hass)
    assert await backup.startup_marker(hass)
    await backup.async_post_backup(hass)
    assert not marker.exists()

    hass.data["kids_phone"] = SimpleNamespace(state={})
    manual = tmp_path / "kids_phone_restore"
    manual.write_text("operator review")
    await backup.async_pre_backup(hass)
    assert marker.read_bytes() == b"" and await restore.marked(hass)
    await backup.async_post_backup(hass)
    assert not marker.exists()

    assert manual.read_text() == "operator review"
    # A reserved marker can predate backup, be substituted during backup, or
    # survive a process exit with no post-backup callback.
    marker.touch()
    await backup.async_pre_backup(hass)
    await backup.async_post_backup(hass)
    assert marker.exists()
    marker.rename(tmp_path / "manual")

    await backup.async_pre_backup(hass)
    marker.rename(tmp_path / "original")
    marker.touch()
    with pytest.raises(RuntimeError, match="marker changed"):
        await backup.async_post_backup(hass)
    assert marker.exists()
    marker.rename(tmp_path / "replacement")

    await backup.async_pre_backup(hass)
    marker.write_text("operator review")
    with pytest.raises(RuntimeError, match="regular file"):
        await backup.async_post_backup(hass)
    assert marker.read_text() == "operator review"
    marker.rename(tmp_path / "edited")

    await backup.async_pre_backup(hass)
    restarted = SimpleNamespace(config=hass.config, data={"kids_phone": hass.data["kids_phone"]},
                                async_add_executor_job=asyncio.to_thread)
    assert await backup.startup_marker(restarted)
    await backup.async_pre_backup(restarted)
    await backup.async_post_backup(restarted)
    assert await backup.startup_marker(restarted)


@pytest.mark.asyncio
async def test_backup_refuses_marker_link(tmp_path):
    from custom_components.kids_phone import backup

    hass = SimpleNamespace(config=SimpleNamespace(path=tmp_path.joinpath),
                           data={"kids_phone": SimpleNamespace(state={})},
                           async_add_executor_job=asyncio.to_thread)
    marker = tmp_path / "kids_phone_backup_hold"
    target = tmp_path / "separate"
    target.write_text("unrelated")
    marker.symlink_to(target)
    with pytest.raises(RuntimeError, match="regular file"):
        await backup.async_pre_backup(hass)
    await backup.async_post_backup(hass)
    assert marker.is_symlink() and target.read_text() == "unrelated"


@pytest.mark.asyncio
@pytest.mark.parametrize("mismatch", [False, True])
async def test_archive_marker_survives_failed_hold_persistence(tmp_path, mismatch):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry
    from custom_components.kids_phone.policy import initial

    hass = HomeAssistant(str(tmp_path))
    marker = tmp_path / "kids_phone_backup_hold"
    marker.touch()
    old = initial("parent")
    with patch.object(Store, "async_load", side_effect=[old, old]), \
         patch.object(Store, "async_save", side_effect=None if mismatch else OSError), \
         patch("homeassistant.components.websocket_api.async_register_command") as register:
        with pytest.raises(RuntimeError if mismatch else OSError):
            await async_setup_entry(hass, None)
        register.assert_not_called()
    assert marker.is_file() and "kids_phone" not in hass.data
