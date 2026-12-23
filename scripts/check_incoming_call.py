"""Exercise the Google dialer on a fresh disposable KidsPair owner emulator."""
import argparse
import re
import subprocess
import time
from xml.etree import ElementTree

AGENT = "org.kidsphone.agent"
HOME = "org.kidsphone.launcher/.Home"
DIALER = "com.google.android.dialer"
PERMISSION = "android.permission.READ_PHONE_STATE"
NUMBER = "2025550147"


def require(ok, reason):
    if not ok:
        raise RuntimeError(reason)


def check(port):
    def adb(*args):
        # Retry only observations across transient ADB transport loss.
        observe = args[:1] == ("shell",) and args[1] in ("getprop", "dumpsys", "dpm")
        for _ in range(6 if observe else 1):
            result = subprocess.run(["adb", "-s", f"emulator-{port}", *args],
                                    timeout=40, capture_output=True)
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
        output = adb("shell", "am", "instrument", "-w", "-e", "incomingPhase", name,
                     "-e", "class", AGENT + ".IncomingCallTest",
                     AGENT + ".test/androidx.test.runner.AndroidJUnitRunner")
        require("OK (1 test)" in output, "Kiosk fixture failed during " + name)

    def state():
        states = re.findall(r"mCallState=(\d+)", adb("shell", "dumpsys", "telephony.registry"))
        require(len(states) == 1, "Expected a single emulator modem")
        return states[0]

    def locked(component, seconds=8):
        until = time.monotonic() + seconds
        while time.monotonic() < until:
            tasks = adb("shell", "dumpsys", "activity", "activities")
            require("mLockTaskModeState=LOCKED" in tasks, "Lock task interrupted")
            if any("ResumedActivity" in row and component in row for row in tasks.splitlines()):
                return
            time.sleep(.15)
        raise RuntimeError("Expected foreground window did not appear")

    def exercise(answer):
        guard()
        locked(HOME)
        require(state() == "0", "Expected idle modem")
        require(adb("emu", "gsm", "call", NUMBER) == "OK", "Synthetic ring failed")
        try:
            locked(DIALER + "/")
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
            until = time.monotonic() + 2
            while state() == "1" and time.monotonic() < until:
                time.sleep(.1)
            require(state() == ("2" if answer else "0"), "Unexpected answer or decline outcome")
            if answer:
                locked(DIALER + "/")
                time.sleep(.5)
                require(state() == "2", "Answered call ended unexpectedly")
            else:
                locked(HOME)
        finally:
            adb("emu", "gsm", "cancel", NUMBER)
        locked(HOME)
        require(state() == "0", "Expected idle modem after hangup")
        print("PASS", "answer and remote hangup" if answer else "decline", "and locked Home")

    guard()
    require(adb("shell", "cmd", "role", "get-role-holders", "android.app.role.DIALER") == DIALER,
            "Expected Google dialer")
    require(PERMISSION + ": granted=false" in adb("shell", "dumpsys", "package", AGENT),
            "Expected fresh Agent with Phone permission ungranted")
    require("mLockTaskModeState=NONE" in adb("shell", "dumpsys", "activity", "activities"),
            "Expected unprepared kiosk")
    adb("shell", "pm", "grant", AGENT, PERMISSION)
    try:
        phase("prepare")
        time.sleep(2)
        exercise(True)
        exercise(False)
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
    check(parser.parse_args().port)
