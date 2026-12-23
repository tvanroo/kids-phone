"""Exercise the Google dialer on a fresh disposable KidsPair owner emulator."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import secrets
import re
import subprocess
import time
from xml.etree import ElementTree

AGENT = "org.kidsphone.agent"
FIXTURE = "org.example.kidsfixture/android.app.Activity"
HOME = "org.kidsphone.launcher/.Home"
DIALER = "com.google.android.dialer"
PERMISSION = "android.permission.READ_PHONE_STATE"
NUMBER = "2025550147"


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def check(port, extended=False, secure=False, interruptions=False):
    run = secrets.token_hex(8)

    def adb(*args):
        # Retry only observations across transient ADB transport loss.
        observe = args[:1] == ("shell",) and args[1] in ("getprop", "dumpsys", "dpm")
        for _ in range(6 if observe else 1):
            result = subprocess.run(["adb", "-s", f"emulator-{port}", *args],
                                    timeout=120 if "instrument" in args else 40, capture_output=True)
            if result.returncode == 0:
                break
            if observe:
                time.sleep(.25)
        require(result.returncode == 0, "Emulator operation failed during " + args[1])
        return result.stdout.decode(errors="replace").strip()

    def guard():
        require(adb("emu", "avd", "name").splitlines()[:1] == ["KidsPair"] and
                adb("shell", "getprop", "ro.kernel.qemu") == "1" and
                adb("shell", "getprop", "sys.boot_completed") == "1" and
                adb("shell", "am", "get-current-user") == "0" and
                AGENT + "/.Admin,DeviceOwner" in adb("shell", "dpm", "list-owners") and
                re.findall(r"Accounts:\s*(\d+)", adb("shell", "dumpsys", "account")) == ["0"],
                "Expected an empty KidsPair Device Owner emulator")

    def phase(name):
        output = adb("shell", "am", "instrument", "-w", "-e", "incomingPhase", name, "-e", "ringRun", run,
                     "-e", "class", AGENT + ".IncomingCallTest",
                     AGENT + ".test/androidx.test.runner.AndroidJUnitRunner")
        lines = re.findall(r"(?:IncomingCallTest|ManagedPinTest)\.kt:\d+", output)
        require("OK (1 test)" in output, f"Kiosk fixture failed during {name} at {lines[:3]}")

    def state():
        states = re.findall(r"mCallState=(\d+)", adb("shell", "dumpsys", "telephony.registry"))
        require(len(states) == 1, "Expected a single emulator modem")
        return states[0]

    def foreground(component):
        tasks = adb("shell", "dumpsys", "activity", "activities")
        require("mLockTaskModeState=LOCKED" in tasks, "Lock task interrupted")
        return any("ResumedActivity" in row and component in row for row in tasks.splitlines())

    def locked(component, seconds=8):
        until = time.monotonic() + seconds
        while not foreground(component):
            require(time.monotonic() < until, "Expected foreground window did not appear")
            time.sleep(.15)

    def secure_call():
        guard()
        locked(HOME)
        require(state() == "0", "Expected idle modem")

        def wait_marker(marker):
            until = time.monotonic() + 25
            while time.monotonic() < until:
                if worker.done():
                    worker.result()
                    raise RuntimeError("Secure test ended before " + marker)
                command = f"run-as {AGENT} sh -c 'if test -f files/{marker}-{run}; then echo ready; fi'"
                if adb("shell", command) == "ready":
                    return
                time.sleep(.15)
            raise RuntimeError("Secure fixture did not reach " + marker)

        with ThreadPoolExecutor(max_workers=1) as executor:
            worker = executor.submit(phase, "secure")
            wait_marker("ring")
            power("Asleep")
            require(adb("emu", "gsm", "call", NUMBER) == "OK", "Synthetic ring failed")
            try:
                wait_marker("answered")
                locked(DIALER + "/")
                require(state() == "2", "Expected active call behind secure keyguard")
            finally:
                adb("emu", "gsm", "cancel", NUMBER)
            worker.result()
        require(state() == "0", "Expected idle modem after hangup")
        locked(HOME)
        print("PASS secure keyguard during ring, answer and hangup, then PIN unlock to locked Home")

    def power(expected):
        until = time.monotonic() + 6
        while time.monotonic() < until:
            if "mWakefulness=" + expected in adb("shell", "dumpsys", "power"):
                return
            time.sleep(.15)
        raise RuntimeError("Expected display state " + expected)

    def agent_pid():
        pid = adb("shell", "pidof " + AGENT + " || true")
        require(not pid or re.fullmatch("[1-9][0-9]*", pid), "Expected a single Agent process")
        return pid

    def phone_notice(missing):
        for _ in range(3):
            locked(HOME)
            xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
            if "</hierarchy>" not in xml:
                continue
            root = ElementTree.fromstring(xml.split("</hierarchy>")[0] + "</hierarchy>")
            labels = {n.get("text") for n in root.iter("node") if n.get("package") == HOME.split("/")[0]}
            notice = "Incoming calls may be hidden. Tell a parent."
            if {"KIDS PHONE", "Phone"} <= labels and (notice in labels) == missing:
                return
        raise RuntimeError("Launcher did not reflect current Phone access")

    def wait_state(expected, seconds=5):
        until = time.monotonic() + seconds
        while state() != expected:
            require(time.monotonic() < until, "Modem did not reach expected state " + expected)
            time.sleep(.1)

    def missed(early):
        guard()
        locked(HOME)
        require(state() == "0", "Expected idle modem")
        require(adb("emu", "gsm", "call", NUMBER) == "OK", "Synthetic ring failed")
        try:
            wait_state("1")
            if early:
                require(foreground(HOME), "Short ring reached dialer before cancellation")
            else:
                locked(DIALER + "/")
                require(state() == "1", "Expected missed call to still be ringing")
        finally:
            adb("emu", "gsm", "cancel", NUMBER)
        wait_state("0")
        locked(HOME)
        # Observe past the Agent's delayed Telecom request. A late dialer
        # appearance must fail immediately, even if Home comes back later.
        until = time.monotonic() + 3
        while time.monotonic() < until:
            require(foreground(HOME), "Home lost focus after missed call")
            time.sleep(.1)
        print("PASS", "short ring" if early else "missed call", "and stable locked Home")

    def exercise(answer, *, app=False, withdraw=False, asleep=False, cold=False, local=False):
        guard()
        source = FIXTURE if app else HOME
        locked(source)
        if cold:
            # Stop only a background, disposable Agent. A force-stop would
            # also change broadcast delivery and invalidate this rehearsal.
            time.sleep(2)
            previous = agent_pid()
            require(previous, "Expected a running Agent before the cold test")
            adb("shell", "am", "kill", AGENT)
            for _ in range(30):
                if not agent_pid():
                    break
                time.sleep(.1)
        if asleep:
            adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
            power("Asleep")
            time.sleep(.6)
            power("Asleep")
        require(state() == "0", "Expected idle modem")
        if cold:
            require(not agent_pid(), "Agent still running before the cold test")
        require(adb("emu", "gsm", "call", NUMBER) == "OK", "Synthetic ring failed")
        try:
            locked(DIALER + "/")
            if cold:
                current = agent_pid()
                require(current and current != previous, "No new Agent process during ringing")
            if asleep:
                power("Awake")
            xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
            require("</hierarchy>" in xml, "Could not observe call UI")
            root = ElementTree.fromstring(xml.split("</hierarchy>")[0] + "</hierarchy>")
            puck = root.find(".//node[@resource-id='" + DIALER + ":id/incoming_call_puck_container']")
            require(puck is not None and puck.get("package") == DIALER, "Expected incoming call control")
            left, top, right, bottom = map(int, re.findall(r"\d+", puck.get("bounds")))
            x, y = (left + right) // 2, (top + bottom) // 2
            height = int(re.findall(r"\d+", root[0].get("bounds"))[-1])
            locked(DIALER + "/", 1)
            require(state() == "1", "Call no longer ringing")
            adb("shell", "input", "swipe", str(x), str(y), str(x),
                str(height // 4 if answer else height - 2), "160")
            wait_state("2" if answer else "0")
            if answer:
                locked(DIALER + "/")
                if withdraw:
                    phase("withdraw")
                    locked(DIALER + "/", 1)
                time.sleep(.5)
                require(state() == "2", "Answered call ended unexpectedly")
                if local:
                    phase("hangup")
                    wait_state("0")
                    locked(source)
            else:
                locked(source)
        finally:
            adb("emu", "gsm", "cancel", NUMBER)
        destination = HOME if withdraw else source
        locked(destination)
        require(state() == "0", "Expected idle modem after hangup")
        event = "answer and remote hangup" if answer else "decline"
        if local:
            event = "answer and local hangup"
        if asleep:
            event += " from sleep"
        if withdraw:
            event += " during withdrawal"
        if cold:
            event += " after Agent process restart"
        print("PASS", event, "and locked return to", destination)

    guard()
    require(adb("shell", "cmd", "role", "get-role-holders", "android.app.role.DIALER") == DIALER,
            "Expected Google dialer")
    require(PERMISSION + ": granted=false" in adb("shell", "dumpsys", "package", AGENT),
            "Expected fresh Agent with Phone permission ungranted")
    require("mLockTaskModeState=NONE" in adb("shell", "dumpsys", "activity", "activities"),
            "Expected unprepared kiosk")
    if extended:
        require(adb("shell", "pm", "path", FIXTURE.split("/")[0]).startswith("package:"),
                "Install the disposable fixture APK first")
    adb("shell", "pm", "grant", AGENT, PERMISSION)
    try:
        phase("prepareApp" if extended else "prepare")
        time.sleep(2)
        exercise(True)
        exercise(False)
        if extended:
            adb("shell", "am", "start", "-n", FIXTURE)
            exercise(False, app=True, cold=True)
            exercise(True, app=True, withdraw=True)
            exercise(True, asleep=True)
        if interruptions:
            guard()
            locked(HOME)
            require(state() == "0", "Expected idle modem before permission loss")
            adb("shell", "pm", "revoke", AGENT, PERMISSION)
            phase("permissionLost")
            phone_notice(True)
            adb("shell", "pm", "grant", AGENT, PERMISSION)
            phase("verify")
            phone_notice(False)
            print("PASS Phone permission loss and restoration on Home and in kiosk report")
            exercise(True, local=True)
            missed(True)
            missed(False)
        if secure:
            secure_call()
        phase("verify")
    finally:
        guard()
        try:
            phase("release")
        finally:
            adb("shell", "pm", "revoke", AGENT, PERMISSION)
    require(PERMISSION + ": granted=false" in adb("shell", "dumpsys", "package", AGENT),
            "Permission restoration failed")
    print("PASS kiosk release and permission restoration")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int, choices=(5586, 5588, 5590))
    parser.add_argument("--extended", action="store_true",
                        help="Also check app withdrawal and screen-off calls with the disposable fixture")
    parser.add_argument("--secure", action="store_true",
                        help="Set a temporary Android PIN on a disposable image. Discard the emulator afterward.")
    parser.add_argument("--interruptions", action="store_true",
                        help="Also test Phone permission recovery, local hangup, a short ring and a missed call")
    args = parser.parse_args()
    check(args.port, args.extended, args.secure, args.interruptions)
