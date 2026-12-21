"""Parent authorization for upgrading both Kids Phone packages together."""
import asyncio
import json
import re
from secrets import token_hex
from unittest.mock import AsyncMock, MagicMock, patch

import pytest

from custom_components.kids_phone.policy import Household, digest, initial


@pytest.fixture
def paired():
    h = Household(initial("parent"))
    h.admin("parent", "child", dict(name="Demo", profile="Young Kids",
                                   overrides={"apps": {"org.example.reader": "hide"}}))
    device, key = token_hex(16), token_hex(32)
    h.state["devices"][device] = dict(child="Demo", confirmed=True, keyHash=digest(key))
    status = dict(revision=h.state["revision"], agent=2, launcher=3, pairedUpdates=True)
    h.phone(device, key, {"status":status})
    args = dict(device=device, expectedRevision=status["revision"], version=4,
                agentSha256=token_hex(32), launcherSha256=token_hex(32), signer=token_hex(32))
    return h, device, key, args, status


def test_pair_fields_expiry_and_stale_cancel(paired, monkeypatch):
    h, device, key, args, status = paired
    now = 1800000000
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: now)
    h.admin("parent", "platform_approval", args)
    h = Household(json.loads(json.dumps(h.state)))
    h.state["devices"][device]["platformApproval"]["private"] = "test"
    grant = h.admin("parent", "read", {})["devices"][device]["platformApproval"]
    assert re.fullmatch("[a-f0-9]{32}",grant["id"])
    assert grant == dict(version=4, agentSha256=args["agentSha256"], launcherSha256=args["launcherSha256"],
                         signer=args["signer"], id=grant["id"], revision=status["revision"], until=now+900)
    assert h.phone(device,key,dict(status=status))["platformApproval"] == grant
    cancel = dict(device=device, id=grant["id"], cancel=True, expectedRevision=status["revision"])
    h.admin("parent","platform_approval",cancel)
    h.admin("parent","platform_approval",args)
    with pytest.raises(ValueError):
        h.admin("parent","platform_approval",cancel)
    assert h.phone(device,key,dict(status=status))["platformApproval"]["id"] != grant["id"]
    now += 900
    assert "platformApproval" not in h.phone(device,key,dict(status=status))
    assert "platformApproval" not in h.state["devices"][device]


def test_pair_only_newer_valid_versions(paired):
    h, device, key, args, status = paired
    for field, values in {
        "version": (True, 0, 3, 4.0, "4", 2100000001),
        "agentSha256": (None, "a"*63, "A"*64, args["launcherSha256"]),
        "launcherSha256": ("z"*64, 42),
        "signer": ("0"*65, False),
        "url": ("https://example.org",),
        "expectedRevision": (1, float(args["expectedRevision"])),
    }.items():
        for value in values:
            with pytest.raises(ValueError):
                h.admin("parent","platform_approval",dict(args,**{field:value}))
    for capability in (None,False,1,"true"):
        h.phone(device,key,dict(status=dict(status,pairedUpdates=capability)))
        with pytest.raises(ValueError):
            h.admin("parent","platform_approval",args)
    for field in ("agent","launcher"):
        for version in (True, 0, -1, "2", 4, 5, None):
            h.phone(device,key,dict(status={**status,field:version}))
            with pytest.raises(ValueError):
                h.admin("parent","platform_approval",args)
    h.phone(device,key,dict(status=status))
    h.state["devices"][device]["confirmed"] = False
    with pytest.raises(ValueError):
        h.admin("parent","platform_approval",args)
    h.state["devices"][device]["confirmed"] = True
    h.admin("parent","platform_approval",args)
    assert "platformApproval" not in h.phone(device,key,dict(status=dict(status,agent=4)))


def test_pair_privileges_exclusivity_and_revocation(paired):
    h, device, key, args, status = paired
    regular = dict(device=device, expectedRevision=status["revision"], package="org.example.reader",
                   version=1, sha256=token_hex(32), signer=token_hex(32))
    rights = {"profiles","manage","updates","devices"}
    h.admin("parent","platform_approval",args)
    for missing in rights:
        h.admin("parent","permissions",dict(user="helper",rights=sorted(rights-{missing})))
        assert "platformApproval" not in h.admin("helper","read",{})["devices"][device]
        with pytest.raises(PermissionError):
            h.admin("helper","platform_approval",args)
    for op, payload in (("platform_approval",args),("apk_approval",regular)):
        with pytest.raises(ValueError):
            h.admin("parent",op,payload)
    h.admin("parent","family",dict(numbers=[]))
    assert "platformApproval" not in h.state["devices"][device]
    regular["expectedRevision"] = args["expectedRevision"] = h.state["revision"]
    h.admin("parent","apk_approval",regular)
    with pytest.raises(ValueError):
        h.admin("parent","platform_approval",args)
    h.admin("parent","apk_approval",dict(cancel=True,device=device,expectedRevision=h.state["revision"],
            id=h.state["devices"][device]["apkApproval"]["id"]))
    h.admin("parent","permissions",dict(user="helper",rights=sorted(rights)))
    h.admin("helper","platform_approval",args)
    h.admin("parent","permissions",dict(user="helper",rights=[]))
    assert "platformApproval" not in h.state["devices"][device]
    h.admin("parent","platform_approval",args)
    h.admin("parent","revoke",dict(device=device))
    assert args["agentSha256"] not in json.dumps(h.state)
    with pytest.raises(KeyError):
        h.phone(device,key,dict(status=status))


@pytest.mark.asyncio
async def test_claim_transaction(paired, tmp_path):
    pytest.importorskip("homeassistant")
    from homeassistant.core import HomeAssistant
    from homeassistant.helpers.storage import Store
    from custom_components.kids_phone import async_setup_entry
    original, device, key, args, status = paired
    hass = HomeAssistant(str(tmp_path))
    http = MagicMock(async_register_static_paths=AsyncMock())
    user = MagicMock(is_active=True,system_generated=False)
    auth = MagicMock(async_get_user=AsyncMock(return_value=user))
    with patch.object(type(hass),"http",http,create=True), \
         patch.object(type(hass),"auth",auth,create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel",new_callable=AsyncMock), \
         patch("homeassistant.components.websocket_api.async_register_command"):
        assert await async_setup_entry(hass,None)
        view = http.register_view.call_args.args[0]
        h = hass.data["kids_phone"]
        h.state = original.state

        async def post(body, proof=key):
            req = MagicMock(content_length=200, headers={"X-Device":device,"X-Device-Proof":proof},
                            json=AsyncMock(return_value=body))
            return await view.post(req)

        def approve():
            h.admin("parent","platform_approval",args)
            return h.state["devices"][device]["platformApproval"]["id"]

        uid = approve()
        body = dict(platformClaim=uid,status=status)
        assert (await post(body,token_hex(32))).status == 403
        for invalid in (dict(body,apkClaim=uid),dict(body,kind="unlock",request=token_hex(16)),
                        dict(platformClaim=uid),dict(body,status=dict(status,revision=0)),
                        dict(body,status=dict(status,launcher=True))):
            assert (await post(invalid)).status == 403
        for harmless in (dict(status=status),dict(apkClaim=uid,status=status),
                         dict(body,platformClaim=token_hex(16))):
            data = json.loads((await post(harmless)).body)
            assert data["platformApproval"]["id"] == uid
            assert "platformClaimed" not in data and "apkClaimed" not in data
        with patch.object(Store,"async_save",side_effect=OSError):
            assert (await post(body)).status == 503
        with patch.object(Store,"async_save",return_value=None):
            assert (await post(body)).status == 503
        assert h.state["devices"][device]["platformApproval"]["id"] == uid
        replies = [json.loads(r.body) for r in await asyncio.gather(post(body),post(body))]
        assert sum(r.get("platformClaimed")==uid for r in replies) == 1
        assert sum(r.get("platformApproval",{}).get("id")==uid for r in replies) == 1
        assert "platformApproval" not in h.state["devices"][device]
        assert h.state["events"][-1]["operation"] == "platform_claim"
        def receipt():
            return h.admin("parent","read",{})["devices"][device]["lastPlatformClaim"]
        assert receipt()==dict(version=4,at=h.state["events"][-1]["at"],reported=False)
        assert "lastPlatformClaim" not in json.loads((await post(body)).body)
        assert not receipt()["reported"]
        assert "lastPlatformClaim" not in json.loads((await post(dict(status=status))).body)
        assert receipt()["reported"]
        h.admin("parent","permissions",dict(user="viewer",rights=["devices"]))
        assert "lastPlatformClaim" not in h.admin("viewer","read",{})["devices"][device]
        assert "platformClaimed" not in json.loads((await post(body)).body)
        for claiming in (False,True):
            uid = approve()
            user.is_active = False
            result = json.loads((await post(dict(body,platformClaim=uid) if claiming else dict(status=status))).body)
            assert "platformClaimed" not in result and "platformApproval" not in result
            assert "platformApproval" not in h.state["devices"][device]
            user.is_active = True


def test_last_claim_is_bounded_and_cannot_be_written_by_phone(paired, monkeypatch):
    h, device, key, args, status = paired
    now = 1800000000
    monkeypatch.setattr("custom_components.kids_phone.policy.time.time", lambda: now)
    def read():
        return h.admin("parent","read",{})["devices"][device]
    forged = dict(version=99,at=now,reported=True)
    h.phone(device,key,dict(status=dict(status,lastPlatformClaim=forged),lastPlatformClaim=forged))
    assert "lastPlatformClaim" not in read() and "lastPlatformClaim" not in read()["status"]
    record = h.state["devices"][device]
    record["lastPlatformClaim"] = dict(version=4,at=now,reported=False,extra="private")
    assert read()["lastPlatformClaim"] == dict(version=4,at=now,reported=False)
    now += 30*86400
    assert "lastPlatformClaim" not in read()



def test_support_loss_withdraws_pending_pair(paired):
    h, device, key, args, status = paired
    h.admin("parent","platform_approval",args)
    previous=h.state["devices"][device]["platformApproval"]["id"]
    for value in (False,True):
        response=h.phone(device,key,dict(status=dict(status,pairedUpdates=value),platformClaim=previous))
        assert "platformApproval" not in response
        assert "platformApproval" not in h.state["devices"][device]
