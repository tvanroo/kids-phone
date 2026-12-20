"""Optional Android to Home Assistant device endpoint test on two disposable AVDs."""
import asyncio
import json
import os
from pathlib import Path
import secrets
import sys

import pytest

pytestmark = pytest.mark.skipif(os.getenv("KIDS_PHONE_PAIR_TEST") != "1", reason="requires two KidsPair AVDs")


async def adb(port, *args, data=None):
    process = await asyncio.create_subprocess_exec(
        "adb", "-s", f"emulator-{port}", *args, stdin=asyncio.subprocess.PIPE,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
    )
    stdout, _ = await asyncio.wait_for(process.communicate(data), 90)
    if process.returncode:
        raise RuntimeError(f"ADB operation failed on test port {port}")
    return stdout


@pytest.mark.asyncio
async def test_pair(tmp_path):
    process=await asyncio.create_subprocess_exec(
        sys.executable,str(Path(__file__).with_name("live_home.py")),
        str(tmp_path),"android",stdout=asyncio.subprocess.PIPE,stderr=asyncio.subprocess.STDOUT)
    output,_=await asyncio.wait_for(process.communicate(),240)
    if process.returncode or b"PASS live Home Assistant" not in output or b" ERROR " in output:
        import re
        frames=re.findall(rb'(?:test_pairing.py|live_home.py)", line [0-9]+|PairingTest.kt:[0-9]+|[a-zA-Z.]+Exception',output)
        raise RuntimeError(f"Device integration failed at {frames[-5:]}")


async def exercise(hass,admin,ca,server_port):
    a, b = 5586, 5588
    for port in (a, b):
        assert (await adb(port, "emu", "avd", "name")).splitlines()[0] == b"KidsPair"
        assert (await adb(port, "shell", "getprop", "sys.boot_completed")).strip() == b"1"

    target=f"tcp:{server_port}"
    forwarded = []
    run = secrets.token_hex(8)

    async def step(port, op, **values):
        payload = json.dumps(dict(run=run, ca=ca.cert_pem.bytes().decode(), **values)).encode()
        await adb(port, "exec-in", "run-as org.kidsphone.agent sh -c 'umask 077; mkdir -p files && cat > files/pair-test'", data=payload)
        result = await adb(port, "shell", "am", "instrument", "-w", "-e", "class",
                           "org.kidsphone.agent.PairingTest", "-e", "pairStep", op,
                           "org.kidsphone.agent.test/androidx.test.runner.AndroidJUnitRunner")
        if b"OK (1 test)" not in result:
            import re
            locations = re.findall(rb"PairingTest.kt:[0-9]+|[a-zA-Z.]+Exception|[a-zA-Z.]+Error", result)
            raise RuntimeError(f"Pair step {op} failed {locations[:2]}")

    async def code(child):
        qr = await admin("pair", child=child, hosts=["https://127.0.0.1:18463"])
        return qr["qr"].split(",", 1)[1]

    try:
        for port in (a,b):
            await adb(port, "reverse", "--no-rebind", "tcp:18463", target)
            forwarded.append(port)
        await admin("family", numbers=["+1"+"2025550100"])
        await admin("child", name="A", profile="Young Kids")
        await admin("child", name="B", profile="Young Kids", overrides={"weekday": 20})
        first = await code("A")
        await step(a, "pair", png=first)
        await step(b, "replay", png=first)
        await step(b, "pair", png=await code("B"))
        devices = {dev["child"]: uid for uid,dev in (await admin("read"))["devices"].items()}
        assert set(devices) == {"A","B"}
        for child,port in (("A",a),("B",b)):
            confirmation=await adb(port,"exec-out","run-as","org.kidsphone.agent","cat","files/fixture-confirm")
            await admin("confirm", device=devices[child], confirmation=confirmation.decode())
        from homeassistant.helpers import entity_registry, device_registry
        entry=hass.config_entries.async_entries("kids_phone")[0]
        device=device_registry.async_get(hass).async_get_or_create(
            config_entry_id=entry.entry_id, identifiers={("mobile_app","demo")})
        registry=entity_registry.async_get(hass)
        def entity(domain):
            return registry.async_get_or_create(domain,"mobile_app","demo_"+domain,
                device_id=device.id,config_entry=entry).entity_id
        tracker=entity("device_tracker")
        sensor=entity("sensor")
        hass.states.async_set(tracker,"home",{"latitude":0,"longitude":0})
        hass.states.async_set(sensor,"unavailable")
        await admin("companion",device=devices["A"],tracker=tracker)
        report=(await admin("read"))["devices"][devices["A"]]
        assert report["companionHealth"]["tracker"]["status"]=="recent"
        assert report["companionHealth"]["sensors"]==[{"status":"unavailable"}]
        assert "latitude" not in str(report)
        await step(a, "sync", expected=60)
        hass.states.async_set("zone.test","0",{"latitude":0,"longitude":0,"radius":125})
        await admin("profile", name="Young Kids", settings={"weekday": 40, "zones":["zone.test"],
                                                            "school":{"zone":"zone.test"}})
        await step(a, "sync", expected=40)
        await step(b, "sync", expected=20)
        await step(a, "request")
        rid, = (await admin("read"))["requests"]
        await admin("decision", id=rid, approve=True, minutes=1)
        await step(a, "accept")
        await admin("revoke", device=devices["A"])
        await step(a, "revoked")
        await step(b, "sync", expected=20)
    finally:
        for port in forwarded:
            await adb(port, "reverse", "--remove", "tcp:18463")
