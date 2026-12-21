"""Profile automations through the registered Home Assistant service and WebSocket."""
import asyncio
from copy import deepcopy
from secrets import token_hex
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
import pytest_asyncio

pytest.importorskip("homeassistant")
import voluptuous as vol
from homeassistant.core import Context, HomeAssistant
from homeassistant.exceptions import HomeAssistantError
from homeassistant.helpers.storage import Store

from custom_components.kids_phone import async_setup_entry
from custom_components.kids_phone.policy import RIGHTS, effective, initial

pytestmark = pytest.mark.asyncio


@pytest_asyncio.fixture
async def family(tmp_path, monkeypatch):
    hass = HomeAssistant(str(tmp_path))
    users = {name: MagicMock(id=name, is_owner=False, is_active=True, system_generated=False)
             for name in ("parent", "guardian", "guest")}
    http = MagicMock(async_register_static_paths=AsyncMock())
    auth = MagicMock(async_get_user=AsyncMock(side_effect=users.get))
    with patch.object(type(hass), "auth", auth, create=True), \
         patch.object(type(hass), "http", http, create=True), \
         patch("homeassistant.components.panel_custom.async_register_panel", new_callable=AsyncMock), \
         patch("homeassistant.helpers.entity_registry.async_get", return_value=MagicMock()), \
         patch("homeassistant.components.websocket_api.async_register_command") as ws:
        assert await async_setup_entry(hass, None)
        home = hass.data["kids_phone"]
        home.state = initial("parent")
        home.state["permissions"].update(guardian=list(RIGHTS), guest=["manage", "profiles", "unlock"])
        home.admin("parent", "child", dict(name="One", profile="Young Kids", overrides={"weekday":35}))
        home.admin("parent", "child", dict(name="Two", profile="Young Kids"))
        for target, settings in (
            ("Study", {"weekday":120, "weekend":45, "weekdayStart":"16:00"}),
            ("Holiday", {"weekend":45, "dns":"resolver.example.org"}),
        ):
            home.admin("parent", "profile", dict(name=target, source="Young Kids", settings=settings))
        rev = home.state["revision"]
        clock = [1800000000]
        monkeypatch.setattr("time.time", lambda: clock[0])

        async def manage(op="read", actor="parent", denied=False, **args):
            conn = MagicMock(user=users[actor])
            await ws.call_args.args[1].__wrapped__(hass, conn, dict(id=1, op=op, args=args))
            assert conn.send_error.called == denied
            assert conn.send_result.called != denied
            if not denied:
                return conn.send_result.call_args.args[1]

        async def trigger(rule, actor=None, **extra):
            await hass.services.async_call("kids_phone", "activate_profile", {"rule":rule, **extra},
                                           blocking=True, context=Context(user_id=actor))

        async def read():
            return (await manage())["children"]["One"]["switchRule"]

        async def arm(target="Study", actor="parent", automatic=True):
            await manage("switch_arm", actor=actor, child="One", target=target,
                         expectedId="", expectedRevision=rev, expectedAutomatic=automatic)
            rule = await read()
            assert rule["state"] == "armed" and rule["target"] == target
            assert rule["expires"] == clock[0] + 86400
            return rule["id"]

        yield SimpleNamespace(home=home, manage=manage, trigger=trigger, read=read, arm=arm,
                              rev=rev, clock=clock, users=users, hass=hass)


async def test_effective_tightening_is_atomic_and_idempotent(family):
    f = family
    args = dict(child="One", target="Study", expectedRevision=f.rev)
    preview = await f.manage("switch_preview", **args)
    assert preview["automatic"] is True
    # The profile would increase weekday time, but the child's override masks that change.
    assert {c["field"]:(c["before"], c["after"]) for c in preview["changes"]} == {
        "weekend":(90, 45), "weekdayStart":("15:00", "16:00")}
    assert (await f.read())["state"] == "off"
    await f.manage("switch_arm", expectedId="", expectedAutomatic=True, denied=True, **(args | {"expectedRevision":f.rev-1}))
    await f.manage("switch_arm", expectedId="", expectedAutomatic=True, denied=True, automatic=True, **args)
    await f.manage("switch_arm", expectedId="", expectedAutomatic=True, denied=True, actor="guest", **args)
    await f.manage("switch_arm", expectedId="", denied=True, **args)
    await f.manage("switch_arm", expectedId="", expectedAutomatic=1, denied=True, **args)
    rule = await f.arm()
    assert "switchRule" not in (await f.manage(actor="guest"))["children"]["One"]
    with pytest.raises(vol.Invalid):
        await f.trigger(rule, target="Holiday")
    with pytest.raises(HomeAssistantError):
        await f.trigger(rule, actor="guest")
    with pytest.raises(HomeAssistantError):
        await f.trigger(token_hex(16))
    before = deepcopy(f.home.state)
    with patch.object(Store, "async_save", side_effect=OSError):
        with pytest.raises(HomeAssistantError):
            await f.trigger(rule)
    assert f.home.state == before
    await asyncio.gather(f.trigger(rule), f.trigger(rule, actor="guardian"))
    assert (await f.read())["state"] == "applied"
    assert f.home.state["revision"] == f.rev + 1
    assert f.home.state["children"]["One"]["profile"] == "Study"
    assert effective(f.home.state, "One")["weekday"] == 35
    assert effective(f.home.state, "One")["weekend"] == 45
    assert effective(f.home.state, "Two")["weekend"] == 90


async def test_sensitive_switch_needs_exact_live_review(family):
    f = family
    rule = await f.arm("Holiday")
    await f.trigger(rule)
    pending = await f.read()
    assert pending["state"] == "pending" and pending["reviewId"]
    assert pending["expires"] == f.clock[0] + 900
    assert "dns" in {c["field"] for c in pending["changes"]}
    f.clock[0] += 30
    await f.trigger(rule)
    assert await f.read() == pending
    args = dict(child="One", expectedId=rule, reviewId=pending["reviewId"], expectedRevision=f.rev)
    for change in ({"child":"Two"}, {"expectedId":token_hex(16)}, {"reviewId":""},
                   {"expectedRevision":f.rev-1}, {"target":"Study"}, {"actor":"guest"}):
        await f.manage("switch_approve", denied=True, **(args | change))
    assert f.home.state["revision"] == f.rev
    assert effective(f.home.state, "One")["weekend"] == 90
    assert effective(f.home.state, "One")["dns"] != "resolver.example.org"
    with patch.object(Store, "async_save", return_value=None):
        await f.manage("switch_approve", denied=True, **args)
    assert await f.read() == pending
    await f.manage("switch_approve", actor="guardian", **args)
    await f.manage("switch_approve", denied=True, **args)
    assert f.home.state["revision"] == f.rev + 1
    assert effective(f.home.state, "One")["dns"] == "resolver.example.org"
    assert effective(f.home.state, "One")["weekend"] == 45


async def test_pause_on_sibling_forces_review_at_trigger(family):
    f = family
    rule = await f.arm()
    assert (await f.read())["automatic"]
    await f.manage("pause_rule", child="Two", expectedRevision=f.rev, package="*", minutes=5,
                   expectedId="", expectedUntil=0)
    pause = (await f.manage())["children"]["Two"]["pauseRule"]["id"]
    await f.hass.services.async_call("kids_phone", "pause_apps", {"rule":pause}, blocking=True)
    await f.trigger(rule)
    pending = await f.read()
    assert pending["state"] == "pending"
    assert (await f.manage())["children"]["Two"]["pauseRule"]["until"] > f.clock[0]
    args = dict(child="One", expectedId=rule, expectedRevision=f.rev, reviewId=pending["reviewId"])
    await f.manage("switch_cancel", **args)
    await f.manage("switch_approve", denied=True, **args)
    with pytest.raises(HomeAssistantError):
        await f.trigger(rule)
    assert f.home.state["revision"] == f.rev


@pytest.mark.parametrize("stage", ["armed", "pending"])
async def test_expiry_survives_clock_rollback(family, stage):
    f = family
    rule = await f.arm("Holiday")
    if stage == "pending":
        await f.trigger(rule)
    saved = await f.read()
    f.clock[0] = saved["expires"]
    assert (await f.read())["state"] == "expired"
    f.clock[0] -= 60
    assert (await f.read())["state"] == "expired"
    if stage == "pending":
        await f.manage("switch_approve", denied=True, child="One", expectedId=rule,
                       expectedRevision=f.rev, reviewId=saved["reviewId"])
    assert f.home.state["revision"] == f.rev


async def test_policy_revision_retires_pending_review(family):
    f = family
    rule = await f.arm("Holiday")
    await f.trigger(rule)
    pending = await f.read()
    await f.manage("profile", name="Holiday", settings={"weekdayStart":"09:00"})
    assert (await f.read())["state"] == "stale"
    for rev in (f.rev, f.rev+1):
        await f.manage("switch_approve", denied=True, child="One", expectedId=rule,
                       expectedRevision=rev, reviewId=pending["reviewId"])
    assert f.home.state["children"]["One"]["profile"] == "Young Kids"


@pytest.mark.parametrize("profile", ["Young Kids", "Study"])
@pytest.mark.parametrize("caller", [None, "guardian"])
async def test_native_zone_access_checked_on_both_sides(family, profile, caller):
    f = family
    zone = "zone.synthetic"
    f.hass.states.async_set(zone, "0", {"latitude":0, "longitude":0, "radius":50})
    f.home.state["profiles"][profile]["zones"] = [zone]
    f.users["guardian"].permissions.check_entity.return_value = False
    args = dict(child="One", target="Study", expectedRevision=f.rev)
    await f.manage("switch_preview", actor="guardian", denied=True, **args)
    await f.manage("switch_arm", actor="guardian", denied=True, expectedId="", expectedAutomatic=True, **args)
    f.users["guardian"].permissions.check_entity.return_value = True
    rule = await f.arm(actor="guardian")
    f.users["guardian"].permissions.check_entity.return_value = False
    with pytest.raises(HomeAssistantError):
        await f.trigger(rule, actor=caller)
    f.users["guardian"].permissions.check_entity.return_value = True
    with pytest.raises(HomeAssistantError):
        await f.trigger(rule)
    assert f.home.state["revision"] == f.rev


async def test_lost_issuer_rights_cannot_revive_review(family):
    f = family
    rule = await f.arm("Holiday", actor="guardian")
    await f.trigger(rule)
    pending = await f.read()
    await f.manage("permissions", user="guardian", rights=[r for r in RIGHTS if r != "updates"])
    await f.manage("permissions", user="guardian", rights=list(RIGHTS))
    await f.manage("switch_approve", denied=True, child="One", expectedId=rule,
                   reviewId=pending["reviewId"], expectedRevision=f.rev)
    assert f.home.state["revision"] == f.rev


async def test_direct_expired_approval_cannot_revive_after_clock_rollback(family):
    f = family
    rule = await f.arm("Holiday")
    await f.trigger(rule)
    pending = await f.read()
    args = dict(child="One", expectedId=rule, expectedRevision=f.rev, reviewId=pending["reviewId"])
    f.clock[0] = pending["expires"]
    # No dashboard refresh between expiry and the attempt on a stale open panel.
    await f.manage("switch_approve", denied=True, **args)
    f.clock[0] -= 30
    await f.manage("switch_approve", denied=True, **args)
    assert (await f.read())["state"] == "expired"
    assert f.home.state["revision"] == f.rev


async def test_review_only_preview_cannot_be_promoted_after_other_approval_clears(family):
    f = family
    args = dict(child="Two", expectedRevision=f.rev, expectedUntil=0)
    await f.manage("pause_rule", expectedId="", package="*", minutes=5, **args)
    pause = (await f.manage())["children"]["Two"]["pauseRule"]["id"]
    preview = await f.manage("switch_preview", child="One", target="Study", expectedRevision=f.rev)
    assert preview["automatic"] is False
    # Another parent retires the pause between preview and arming, without a policy edit.
    await f.manage("pause_rule", expectedId=pause, package="", minutes=0, **args)
    current = await f.manage("switch_preview", child="One", target="Study", expectedRevision=f.rev)
    assert current["automatic"] is True
    rule = await f.arm(automatic=preview["automatic"])
    await f.trigger(rule)
    assert (await f.read())["state"] == "pending"
    assert f.home.state["revision"] == f.rev


async def test_texting_change_requires_review_even_with_stricter_hours(family):
    f = family
    f.home.state["profiles"]["Study"]["texting"] = "off"
    rule = await f.arm("Study", automatic=False)
    await f.trigger(rule)
    pending = await f.read()
    assert pending["state"] == "pending"
    assert dict(field="texting", before="approved", after="off") in pending["changes"]
    assert effective(f.home.state, "One")["texting"] == "approved"
    args = dict(child="One", expectedId=rule, reviewId=pending["reviewId"], expectedRevision=f.rev)
    await f.manage("switch_approve", actor="guest", denied=True, **args)
    await f.manage("switch_approve", actor="guardian", **args)
    assert effective(f.home.state, "One")["texting"] == "off"


async def test_three_children_require_a_fresh_review_after_sibling_activity(family):
    f = family
    await f.manage("child", name="Three", profile="Young Kids")
    f.rev = f.home.state["revision"]
    await f.manage("switch_arm", child="One", target="Holiday", expectedId="",
                   expectedRevision=f.rev, expectedAutomatic=False)
    rule = (await f.read())["id"]
    await f.trigger(rule)
    pending = await f.read()
    args = dict(child="One", expectedId=rule, expectedRevision=f.rev, reviewId=pending["reviewId"])
    for child in ("Two", "Three"):
        await f.manage("pause_rule", child=child, expectedRevision=f.rev, package="*",
                       minutes=5, expectedId="", expectedUntil=0)
    # No intervening dashboard read. Reject the stale click in the transaction itself.
    await f.manage("switch_approve", denied=True, **args)
    current = await f.read()
    assert current["expires"] == pending["expires"] and current["reviewId"] != pending["reviewId"]
    assert current["impact"]["pauses"] == 2
    assert f.home.state["revision"] == f.rev
    assert f.home.state["children"]["One"]["profile"] == "Young Kids"
    args["reviewId"] = current["reviewId"]
    pause = (await f.manage())["children"]["Three"]["pauseRule"]["id"]
    await f.hass.services.async_call("kids_phone", "pause_apps", {"rule":pause}, blocking=True)
    # Same number of rules, but one is now running. A different parent's refresh
    # must invalidate the original approval without extending its deadline.
    changed = (await f.manage(actor="guardian"))["children"]["One"]["switchRule"]
    assert changed["reviewId"] != current["reviewId"]
    assert changed["expires"] == pending["expires"]
    assert changed["impact"]["activePauses"] == 1
    await f.manage("switch_approve", denied=True, **args)
    assert (await f.manage())["children"]["Three"]["pauseRule"]["until"] > f.clock[0]
    args["reviewId"] = changed["reviewId"]
    await f.manage("switch_approve", **args)
    assert f.home.state["revision"] == f.rev + 1
    assert f.home.state["children"]["One"]["profile"] == "Holiday"
    assert (await f.manage())["children"]["Three"]["pauseRule"]["stale"]


async def test_parallel_reviews_stabilize_without_exposing_sibling_identifiers(family):
    f = family
    first = await f.arm("Holiday", automatic=False)
    await f.trigger(first)
    before = await f.read()
    await f.manage("switch_arm", child="Two", target="Study", expectedRevision=f.rev,
                   expectedAutomatic=False, expectedId="")
    other = (await f.manage())["children"]["Two"]["switchRule"]["id"]
    armed = await f.read()
    assert armed["reviewId"] != before["reviewId"] and armed["impact"]["switches"] == 1
    await f.trigger(other)
    pending = await f.read()
    assert pending["reviewId"] != armed["reviewId"]
    assert pending["impact"] == armed["impact"]
    assert other not in str(pending) and "reviewScope" not in pending
    assert pending == await f.read()
    await f.manage("switch_approve", denied=True, child="One", expectedId=first,
                   expectedRevision=f.rev, reviewId=armed["reviewId"])
    assert (await f.manage())["children"]["Two"]["switchRule"]["state"] == "pending"


async def test_restricted_sibling_does_not_expose_rule_counts(family):
    f = family
    zone = "zone.synthetic"
    f.hass.states.async_set(zone, "0", {"latitude":0, "longitude":0, "radius":50})
    f.home.state["children"]["Two"]["overrides"]["zones"] = [zone]
    f.users["guardian"].permissions.check_entity.return_value = False
    await f.manage("pause_rule", child="Two", expectedRevision=f.rev, package="*", minutes=5,
                   expectedId="", expectedUntil=0)
    args = dict(child="One", target="Study", expectedRevision=f.rev)
    assert (await f.manage("switch_preview", **args))["impact"]["pauses"] == 1
    preview = await f.manage("switch_preview", actor="guardian", **args)
    assert preview["impact"] is None and preview["automatic"] is False
    rule = await f.arm("Study", automatic=False)
    await f.trigger(rule)
    pending = await f.read()
    args = dict(child="One", expectedId=rule, expectedRevision=f.rev, reviewId=pending["reviewId"])
    await f.manage("switch_approve", actor="guardian", denied=True, **args)
    assert f.home.state["revision"] == f.rev
    await f.manage("switch_approve", **args)
    assert f.home.state["revision"] == f.rev + 1


async def test_pre_upgrade_review_requires_refresh_without_extending_deadline(family):
    f = family
    first = await f.arm("Holiday", automatic=False)
    await f.trigger(first)
    before = await f.read()
    f.home.state["switchRules"]["One"].pop("reviewScope")
    await f.manage("switch_approve", denied=True, child="One", expectedId=first,
                   expectedRevision=f.rev, reviewId=before["reviewId"])
    after = await f.read()
    assert after["reviewId"] != before["reviewId"]
    assert after["expires"] == before["expires"]
    assert after["state"] == "pending"


async def test_first_refresh_after_pause_issuer_deactivation_is_consistent(family):
    f = family
    await f.manage("pause_rule", actor="guardian", child="Two", expectedRevision=f.rev,
                   package="*", minutes=5, expectedId="", expectedUntil=0)
    pause = (await f.manage())["children"]["Two"]["pauseRule"]["id"]
    await f.hass.services.async_call("kids_phone", "pause_apps", {"rule":pause}, blocking=True)
    await f.trigger(await f.arm("Holiday", automatic=False))
    before = await f.read()
    assert before["impact"]["activePauses"] == 1
    f.users["guardian"].is_active = False
    children = (await f.manage())["children"]
    assert children["Two"]["pauseRule"]["stale"]
    first = children["One"]["switchRule"]
    assert first["impact"]["activePauses"] == 0
    assert first["reviewId"] != before["reviewId"]
    assert first == await f.read()


async def test_uncertain_save_cannot_be_overwritten_or_replayed(family):
    f = family
    rule = await f.arm("Holiday", automatic=False)
    await f.trigger(rule)
    args = dict(child="One", expectedId=rule, expectedRevision=f.rev,
                reviewId=(await f.read())["reviewId"])
    with patch.object(Store, "async_load", side_effect=OSError):
        await f.manage("switch_approve", denied=True, **args)
        await f.manage("access", denied=True)
        await f.manage("read", denied=True)
    # Simulate a readable but unexpected file. It must never be overwritten.
    with patch.object(Store, "async_load", return_value={"revision": 999}), \
         patch.object(Store, "async_save") as save:
        await f.manage("request_events", enabled=True, denied=True)
        save.assert_not_called()
    await f.manage("switch_approve", denied=True, **args)
    assert (await f.read())["state"] == "applied"
    assert f.home.state["revision"] == f.rev + 1
    assert sum(e["operation"] == "switch_apply" for e in f.home.state["events"]) == 1


async def test_disconnected_approver_does_not_release_an_inflight_write(family):
    f = family
    rule = await f.arm("Holiday", automatic=False)
    await f.trigger(rule)
    entered, release = asyncio.Event(), asyncio.Event()
    original = Store.async_save

    async def delayed_save(store, data):
        entered.set()
        await release.wait()
        await original(store, data)

    with patch.object(Store, "async_save", delayed_save):
        caller = asyncio.create_task(f.manage("switch_approve", child="One", expectedId=rule,
                                             expectedRevision=f.rev, reviewId=(await f.read())["reviewId"]))
        await asyncio.wait_for(entered.wait(), 3)
        caller.cancel()
        with pytest.raises(asyncio.CancelledError):
            await caller
        next_read = asyncio.create_task(f.read())
        await asyncio.sleep(0)
        release.set()
        assert (await asyncio.wait_for(next_read, 3))["state"] == "applied"
    assert f.home.state["revision"] == f.rev + 1
