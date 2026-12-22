"""Credential repair through the registered Home Assistant WebSocket and phone endpoint."""
import asyncio
import json
import re
from secrets import token_hex
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
import pytest_asyncio

pytest.importorskip("homeassistant")
import segno
from homeassistant.core import HomeAssistant
from homeassistant.helpers.storage import Store

from custom_components.kids_phone import async_setup_entry
from custom_components.kids_phone.policy import RIGHTS, digest, initial

pytestmark = pytest.mark.asyncio


@pytest_asyncio.fixture
async def family(tmp_path, monkeypatch):
    hass = HomeAssistant(str(tmp_path))
    users = {name: MagicMock(id=name, is_owner=name=="owner", is_admin=True,
                             is_active=True, system_generated=False) for name in ("owner", "admin")}
    auth = MagicMock(async_get_user=AsyncMock(side_effect=users.get),
                     async_get_users=AsyncMock(return_value=list(users.values())))
    http = MagicMock(async_register_static_paths=AsyncMock())
    with patch.object(type(hass), "auth", auth, create=True), \
         patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        home = hass.data["kids_phone"]
        home.state = initial("owner")
        home.state["permissions"]["admin"] = list(RIGHTS)
        home.admin("owner", "child", dict(name="Demo", profile="Young Kids",
                                          overrides={"apps":{"org.example.reader":"hide"}}))
        device, sibling = token_hex(16), token_hex(16)
        old, other, candidate = token_hex(32), token_hex(32), token_hex(32)
        for key, proof in ((device, old), (sibling, other)):
            home.state["devices"][key] = dict(child="Demo", keyHash=digest(proof), confirmed=True)
        rev = home.state["revision"]
        clock = [1800000000]
        monkeypatch.setattr("time.time", lambda: clock[0])
        view = http.register_view.call_args.args[0]

        async def manage(op="read", actor="owner", denied=False, **args):
            conn = MagicMock(user=users[actor])
            await ws.call_args.args[1].__wrapped__(hass, conn, dict(id=1, type="kids_phone/manage", op=op, args=args))
            assert conn.send_error.called == denied
            assert conn.send_result.called != denied
            if not denied:
                return conn.send_result.call_args.args[1]

        async def phone(body, proof=candidate, target=device, expected=200):
            req = MagicMock(content_length=256, headers={"X-Device":target, "X-Device-Proof":proof},
                            json=AsyncMock(return_value=body))
            response = await view.post(req)
            if expected is None:
                return response
            assert response.status == expected
            if expected == 200:
                return json.loads(response.body)

        async def read():
            return (await manage())["devices"][device]["credentialRepair"]

        start = dict(device=device, expectedRevision=rev, expectedId="")
        async def begin():
            captured = []
            make = segno.make
            def capture(raw, **kwargs):
                captured.append(json.loads(raw))
                return make(raw, **kwargs)
            with patch.object(segno, "make", capture):
                result = await manage("repair_begin", **start)
            payload, = captured
            assert set(payload) == {"device", "repairTicket"} and payload["device"] == device
            assert result["qr"].startswith("data:image/png")
            assert result["expires"] == clock[0]+180
            assert re.fullmatch("[0-9a-f]{32}", result["id"])
            assert (await read())["state"] == "scan"
            return dict(start, expectedId=result["id"]), dict(repairTicket=payload["repairTicket"],
                                                              status={"revision":rev})

        async def scan():
            args, body = await begin()
            reply = await phone(body)
            assert set(reply) == {"confirmation", "repairPending"} and reply["repairPending"] is True
            assert re.fullmatch("[0-9a-f]{8}", reply["confirmation"])
            return dict(args, code=reply["confirmation"]), body

        yield SimpleNamespace(home=home, hass=hass, users=users, device=device, sibling=sibling, old=old,
                              other=other, candidate=candidate, clock=clock, rev=rev, start=start,
                              begin=begin, scan=scan, phone=phone, manage=manage, read=read)


async def test_single_use_and_atomic_device_scoped_handoff(family):
    f = family
    first, second = token_hex(16), token_hex(16)
    for device, proof, rid in ((f.device, f.old, first), (f.sibling, f.other, second)):
        await f.phone(dict(kind="unlock", request=rid), proof, device)
        await f.manage("decision", id=rid, approve=True, minutes=1)
        await f.manage("apk_approval", device=device, expectedRevision=f.rev, package="org.example.reader",
                       version=1, signer=token_hex(32), sha256=token_hex(32))
    original = (await f.phone({}, f.old))["policy"]
    args, body = await f.scan()
    assert (await f.read())["state"] == "confirm"
    panel = json.dumps(await f.manage())
    for secret in (args["code"], body["repairTicket"], f.old, f.candidate):
        assert json.dumps(secret) not in panel and json.dumps(secret) not in json.dumps(f.home.state)
    await f.phone(body, expected=403)
    await f.phone({}, expected=403)
    await f.phone({"repairProbe":True}, expected=403)
    assert (await f.phone({}, f.old))["policy"] == original
    for change in ({"device":f.sibling}, {"expectedId":token_hex(16)}, {"expectedRevision":f.rev-1},
                   {"actor":"admin"}, {"approve":True}):
        await f.manage("repair_confirm", denied=True, **(args | change))
    with patch.object(Store, "async_save", side_effect=OSError):
        await f.manage("repair_confirm", denied=True, **args)
    await f.phone({"repairProbe":True}, expected=403)
    assert (await f.phone({}, f.old))["policy"] == original
    assert (await f.manage("repair_confirm", **args))["ok"]
    await f.manage("repair_confirm", denied=True, **args)
    await f.phone({}, f.old, expected=403)
    await f.phone(body, expected=403)
    assert await f.phone({"repairProbe":True}) == {"repairReady":True}
    assert await f.phone({"repairProbe":True}) == {"repairReady":True}
    reply = await f.phone({})
    assert reply["policy"] == original and "apkApproval" not in reply
    assert set(f.home.state["requests"]) == {second}
    assert "apkApproval" in await f.phone({}, f.other, f.sibling)
    assert (await f.read())["state"] == "idle"


async def test_owner_and_registration_required(family):
    f = family
    assert "credentialRepair" not in (await f.manage(actor="admin"))["devices"][f.device]
    await f.manage("repair_begin", actor="admin", denied=True, **f.start)
    f.home.state["permissions"]["owner"].remove("updates")
    await f.manage("repair_begin", denied=True, **f.start)
    f.home.state["permissions"]["owner"] = list(RIGHTS)
    record = f.home.state["devices"][f.device]
    record["rollbackDetected"] = True
    await f.manage("repair_begin", denied=True, **f.start)
    record.pop("rollbackDetected")
    record["confirmed"] = False
    await f.manage("repair_begin", denied=True, **f.start)
    record["confirmed"] = True
    f.home.state["restorePending"] = {f.device: f.home.state["devices"].pop(f.device)}
    await f.manage("repair_begin", denied=True, **f.start)


async def test_current_zone_permission_required_again_at_confirmation(family):
    f = family
    zone = "zone.synthetic"
    f.hass.states.async_set(zone, "0", dict(latitude=0, longitude=0, radius=100))
    f.home.state["profiles"]["Young Kids"]["zones"] = [zone]
    owner = f.users["owner"]
    owner.permissions.check_entity.return_value = False
    await f.manage("repair_begin", denied=True, **f.start)
    owner.permissions.check_entity.return_value = True
    args, _ = await f.scan()
    owner.permissions.check_entity.return_value = False
    await f.manage("repair_confirm", denied=True, **args)
    await f.phone({}, expected=403)
    assert "policy" in await f.phone({}, f.old)


async def test_ticket_binding_strict_payload_and_cancel(family):
    f = family
    args, body = await f.begin()
    await f.phone(body, target=f.sibling, expected=403)
    await f.phone(body, proof=f.old, expected=403)
    for invalid in ({"status":{"revision":True}}, {"status":{"revision":0}},
                    {"status":{"revision":f.rev+1}}, {"repairProbe":True}, {"request":token_hex(16)}):
        await f.phone(body | invalid, expected=403)
    with patch.object(Store, "async_save", side_effect=OSError):
        await f.phone(body, expected=503)
    assert (await f.read())["state"] == "scan"
    results = await asyncio.gather(*(f.phone(body, expected=None) for _ in range(2)))
    assert sorted(response.status for response in results) == [200, 403]
    code = next(json.loads(response.body)["confirmation"] for response in results if response.status == 200)
    await f.manage("repair_cancel", denied=True, actor="admin", **args)
    await f.manage("repair_cancel", **args)
    await f.manage("repair_confirm", denied=True, code=code, **args)
    await f.phone({"repairProbe":True}, expected=403)
    assert "policy" in await f.phone({}, f.old)


async def test_three_wrong_codes_end_repair(family):
    f = family
    args, _ = await f.scan()
    wrong = ("0" if args["code"][0] != "0" else "1") + args["code"][1:]
    for left in (2, 1, 0):
        assert await f.manage("repair_confirm", **dict(args, code=wrong)) == {"ok":False, "remaining":left}
        if left:
            assert (await f.read())["attempts"] == 3 - left
    assert await f.read() == dict(state="idle", id="", expires=0, attempts=0)
    await f.manage("repair_confirm", denied=True, **args)
    await f.phone({}, expected=403)
    assert "policy" in await f.phone({}, f.old)


@pytest.mark.parametrize("change", ["expired", "revision", "revoked"])
async def test_stale_confirmation_never_activates(family, change):
    f = family
    args, _ = await f.scan()
    if change == "expired":
        f.clock[0] += 180
    elif change == "revision":
        await f.manage("family", numbers=[])
    else:
        await f.manage("revoke", device=f.device)
    await f.manage("repair_confirm", denied=True, **args)
    if change == "expired":
        f.clock[0] -= 1
        await f.manage("repair_confirm", denied=True, **args)
    if change == "revision":
        await f.manage("repair_confirm", denied=True, **dict(args, expectedRevision=f.rev+1))
    await f.phone({"repairProbe":True}, expected=403)
    await f.phone({}, f.old, expected=403 if change=="revoked" else 200)


async def test_approved_candidate_survives_backup_before_first_sync(family):
    from custom_components.kids_phone.restore import quarantine
    f = family
    args, _ = await f.scan()
    assert (await f.manage("repair_confirm", **args))["ok"]
    f.home.state = quarantine(f.home.state)
    await f.phone({"repairProbe":True}, expected=403)
    del f.home.state["restoreHold"]
    await f.phone({"repairProbe":True}, f.old, expected=403)
    assert await f.phone({"repairProbe":True}) == {"repairReady":True}
    assert await f.phone({}) == {"restoreHold":True}


async def test_owner_change_invalidates_panel_and_denies_repair(family):
    f = family
    before = (await f.manage())["accessStamp"]
    assert (await f.manage("access"))["accessStamp"] == before
    f.users["owner"].is_owner = False
    await f.manage("access", denied=True)
    await f.manage("read", denied=True)
    assert "credentialRepair" not in (await f.manage(actor="admin"))["devices"][f.device]


async def test_contact_reports_require_contacts_and_follow_child_freshness(family):
    f = family
    f.home.state["permissions"]["admin"] = ["unlock"]
    f.home.state["profiles"]["Young Kids"]["staleMinutes"] = 5
    await f.phone({"status":{"revision":f.rev}}, f.old)
    assert "contactReports" not in await f.manage(actor="admin")
    await f.manage("access", actor="admin", reports=True, contactStamp="", denied=True)
    f.home.state["permissions"]["admin"] = ["contacts"]

    async def receipt():
        view = await f.manage(actor="admin")
        live = await f.manage("access", actor="admin", reports=True, contactStamp=view["contactStamp"])
        assert view["contactReports"] == live["contactReports"]
        row, = [r for r in live["contactReports"] if r["suffix"] == f.device[-6:]]
        return row["receipt"]

    assert await receipt() == "current"
    f.clock[0] += 301
    assert await receipt() == "stale"
    await f.phone({"status":{"revision":f.rev+1}}, f.old)
    assert await receipt() == "hold"


async def test_live_school_observation_respects_zone_permissions(family):
    f = family
    f.home.admin("owner","profile",dict(name="Young Kids",settings={
        "zones":["zone.school"],"school":{"zone":"zone.school"}}))
    f.users["admin"].permissions.check_entity.return_value = False
    status = dict(revision=f.home.state["revision"], owner=True, schoolAccess=True)
    await f.phone({"status":status},f.old)
    async def poll(actor, stamp="0"*64):
        return await f.manage("access", actor=actor, reports=True, phoneStamp=stamp)
    owner = await poll("owner")
    assert owner["phoneReports"][f.device]["status"]["schoolAccess"]
    hidden = await poll("admin")
    for row in (hidden["phoneReports"][f.device], (await f.manage(actor="admin"))["devices"][f.device]):
        assert "schoolConfigured" not in row and "schoolAccess" not in row["status"]
    await f.phone({"status":dict(status,schoolAccess=False)},f.old)
    assert "phoneReports" not in await poll("admin",hidden["reportStamp"])
    assert not (await poll("owner",owner["reportStamp"]))["phoneReports"][f.device]["status"]["schoolAccess"]


async def test_live_phone_reports_use_the_readers_scope_and_expire(family):
    f = family
    f.home.state["permissions"]["admin"] = ["unlock"]
    f.home.state["profiles"]["Young Kids"]["staleMinutes"] = 5
    initial = await f.manage(actor="admin")
    assert initial["livePhoneReports"]
    stamp = initial["reportStamp"]
    async def poll(previous, actor="admin"):
        return await f.manage("access", actor=actor, reports=True, phoneStamp=previous)
    assert "phoneReports" not in await poll(stamp)
    await f.manage("access", phoneStamp=stamp, denied=True)
    await f.manage("access", reports=True, phoneStamp=42, denied=True)
    await f.manage("access", reports=True, phoneStamp="short", denied=True)
    await f.phone({"status":dict(revision=f.rev, owner=True, smsSend=True,
                                  apps={"org.example.reader":"hidden"})},f.old)
    live = await poll(stamp)
    row = live["phoneReports"][f.device]
    assert set(row) == {"child","last","freshness","rollbackDetected","status"}
    assert row["status"] == {"revision":f.rev,"owner":True}
    assert row["freshness"]=="recent" and live["revision"]==f.rev
    assert "phoneReports" not in await poll(live["reportStamp"])
    assert (await poll(stamp,"owner"))["phoneReports"][f.device]["status"]["smsSend"]
    f.clock[0] += 301
    stale = await poll(live["reportStamp"])
    assert stale["phoneReports"][f.device]["freshness"]=="stale"
    f.home.state["permissions"]["admin"] = []
    await f.manage("access", actor="admin", reports=True, phoneStamp=stamp, denied=True)


async def test_live_assignment_report_obeys_rights_and_independent_expiry(family):
    f = family
    from custom_components.kids_phone import studio
    studio.change(f.home.state, dict(op="assign", child="Demo", rows={"everyday":{"optional":"1"}}))
    revision = f.home.state["revision"]
    f.home.state["permissions"]["admin"] = ["manage","profiles","contacts"]
    pkg = "com.apple.android.music"
    await f.phone(dict(status=dict(revision=revision), studioStatus=dict(
        revision=revision, period="Everyday", apps={pkg:"requested"})), f.old)
    async def reports(actor, stamp="0"*64):
        return await f.manage("access", actor=actor, reports=True, phoneStamp=stamp)
    owner = await reports("owner")
    assert owner["phoneReports"][f.device]["studioStatus"]["apps"] == {pkg:"requested"}
    assert "studioStatus" not in (await reports("admin"))["phoneReports"][f.device]
    f.clock[0] += 900
    await f.phone(dict(status=dict(revision=revision)), f.old)
    row = (await reports("owner", owner["reportStamp"]))["phoneReports"][f.device]
    assert row["freshness"]=="recent" and "studioStatus" not in row


async def test_refresh_notice_tracks_only_visible_phone_reports(family):
    f = family
    f.home.state["permissions"]["admin"] = ["unlock"]
    f.home.state["profiles"]["Young Kids"]["staleMinutes"] = 5
    status = dict(revision=f.rev, owner=True, apps={"org.example.reader":"hidden"})
    await f.phone({"status":status},f.old)
    async def stamp(actor):
        result = await f.manage("access",actor=actor,reports=True)
        assert set(result) == {"accessStamp","reportStamp"}
        return result["reportStamp"]
    owner = (await f.manage())["reportStamp"]
    guest = (await f.manage(actor="admin"))["reportStamp"]
    assert await stamp("owner") == owner and await stamp("admin") == guest
    await f.manage("access",reports=1,denied=True)
    await f.manage("access",reports=True,unexpected=True,denied=True)
    # Same reported second and revision, only the owner can see the new app result.
    await f.phone({"status":dict(status,apps={"org.example.reader":"failed"})},f.old)
    assert await stamp("owner") != owner and await stamp("admin") == guest
    f.clock[0] += 301
    assert await stamp("admin") != guest
    assert (await f.manage(actor="admin"))["devices"][f.device]["freshness"] == "stale"
    f.home.state["permissions"]["admin"] = []
    await f.manage("access",actor="admin",reports=True,denied=True)


async def test_account_setup_bound_to_device_parent_and_request(family):
    from custom_components.kids_phone.accounts import CHECKS
    f = family
    payload = dict(device=f.device, expectedId="", kind="workspace", action="add",
                   reviewed=True, email="student@example.org")
    await f.manage("account_setup", denied=True, **payload)
    report = dict.fromkeys(CHECKS, False)
    report.update(google=True, emmInstalled=True, relay=True)
    await f.phone(dict(accountChecks=report), f.old)
    for invalid in ({"password": True}, {"reviewed": False}, {"kind": "other"}, {"email": "bad"}):
        await f.manage("account_setup", denied=True, **(payload | invalid))
    await f.manage("account_setup", **payload)
    await f.manage("account_setup", denied=True, **payload)
    assert "accountSetup" not in await f.phone({}, f.old)
    assert "accountSetup" not in await f.phone({"accountParent":True}, f.other, f.sibling)
    assert "student" not in str(f.home.state["events"])
    view = (await f.manage())["devices"][f.device]
    assert view["accountChecks"]["relay"] and view["accountSetup"]["stage"] == "queued"
    request = (await f.phone({"accountParent":True}, f.old))["accountSetup"]
    assert request["email"] == payload["email"] and request["stage"] == "review"
    command = dict(accountParent=True, accountChecks=report, accountCommand=dict(id=request["id"], step="open"))
    assert "accountOpen" not in await f.phone(command | {"accountChecks":report | {"restricted":True}}, f.old)
    assert (await f.phone(command, f.old))["accountOpen"] == request["id"]
    assert "accountOpen" not in await f.phone(command, f.old)
    command["accountCommand"]["step"] = "confirmed"
    assert (await f.phone(command, f.old))["accountSetup"]["stage"] == "confirmed"
    f.home.state["permissions"]["admin"] = ["devices"]
    assert "accountSetup" not in (await f.manage(actor="admin"))["devices"][f.device]
    await f.manage("account_setup", actor="admin", denied=True, **payload)
    await f.manage("account_setup", action="cancel", device=f.device, expectedId=request["id"])
    assert "accountSetup" not in (await f.manage())["devices"][f.device]


@pytest.mark.parametrize("kind", ["personal","school","workspace","supervised"])
async def test_account_expiry_and_revalidation(family,kind):
    from custom_components.kids_phone.accounts import CHECKS
    f = family
    report = dict.fromkeys(CHECKS, False) | {"google":True}
    await f.phone(dict(accountChecks=report),f.old)
    payload = dict(device=f.device, expectedId="", kind=kind, action="remove",
                   reviewed=True, email="student@example.org")
    await f.manage("account_setup", actor="admin", **payload)
    f.clock[0]+=901
    assert "accountSetup" not in await f.phone({"accountParent": True},f.old)
    old=(await f.manage())["devices"][f.device]["accountSetup"]
    assert old["stage"]=="expired"
    await f.manage("account_setup", actor="admin", **(payload | {"expectedId":old["id"]}))
    f.users["admin"].is_active=False
    assert "accountSetup" not in await f.phone({"accountParent": True},f.old)


async def test_parent_cards_require_unlock_on_read_and_refresh(family):
    f = family
    request = token_hex(16)
    await f.phone(dict(kind="unlock", request=request), f.old)
    for right in ("unlock", "manage"):
        f.home.state["permissions"]["admin"] = [right]
        view = await f.manage(actor="admin")
        live = await f.manage("access", actor="admin", reports=True, phoneStamp=view["reportStamp"])
        for response in (view, live):
            if right == "unlock":
                assert response["parentRequests"][request]["device"] == f.device
            else:
                assert "parentRequests" not in response


async def test_agent_texting_report_replaced_and_scoped_on_live_refresh(family):
    f = family
    f.home.state["permissions"]["admin"] = ["unlock"]
    status = dict(revision=f.rev, parent=False, textingModes=True, agentTexting="receive")

    async def poll(actor):
        view = await f.manage(actor=actor)
        live = await f.manage("access", actor=actor, reports=True, phoneStamp="0"*64)
        assert view["devices"][f.device]["status"] == live["phoneReports"][f.device]["status"]
        return live["phoneReports"][f.device]["status"].get("agentTexting"), live["reportStamp"]

    await f.phone({"status":status}, f.old)
    mode, before = await poll("owner")
    assert mode == "receive"
    hidden, stamp = await poll("admin")
    assert hidden is None
    await f.phone({"status":dict(status, agentTexting="off")}, f.old)
    mode, after = await poll("owner")
    assert mode == "off" and after != before
    assert await poll("admin") == (None, stamp)
    f.clock[0] += 86400
    assert (await poll("owner"))[0] is None
    for change in (dict(parent=True), dict(textingModes=1), dict(revision=f.rev-1),
                   dict(agentTexting="other"), dict(agentTexting={}), dict(parent=0)):
        await f.phone({"status":status | change}, f.old)
        assert (await poll("owner"))[0] is None
        assert "agentTexting" not in f.home.state["devices"][f.device]["status"]


async def test_line_report_is_current_boolean_and_contacts_scoped(family):
    f = family
    f.home.state["permissions"]["admin"] = ["unlock"]

    async def read(actor):
        initial = await f.manage(actor=actor)
        live = await f.manage("access", actor=actor, reports=True, phoneStamp="0"*64)
        status = live["phoneReports"][f.device]["status"]
        assert initial["devices"][f.device]["status"] == status
        assert "subscriptionId" not in status
        return status.get("smsLine"), live["reportStamp"]

    base = dict(revision=f.rev, sms=True, smsLine=True, subscriptionId=7)
    await f.phone({"status":base}, f.old)
    assert (await read("owner"))[0] is True
    hidden, stamp = await read("admin")
    assert hidden is None
    await f.phone({"status":dict(base, smsLine=False)}, f.old)
    assert (await read("owner"))[0] is False
    assert await read("admin") == (None, stamp)
    f.clock[0] += 86400
    assert (await read("owner"))[0] is None
    for change in (dict(sms=False), dict(revision=f.rev-1), dict(smsLine=1), dict(smsLine=None)):
        await f.phone({"status":base | change}, f.old)
        assert (await read("owner"))[0] is None
        stored = f.home.state["devices"][f.device]["status"]
        assert "smsLine" not in stored and "subscriptionId" not in stored
