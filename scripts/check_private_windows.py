"""Observe Android window policy on an empty, ordinary KidsPair emulator."""
import argparse
from concurrent.futures import ThreadPoolExecutor
import re
import subprocess
import time

MARKER = "org.example.windowmarker"
HOME = "org.kidsphone.launcher"
AGENT = "org.kidsphone.agent"


def adb(*args):
    return subprocess.run(["adb", "-s", "emulator-5588", *args], check=True,
                          capture_output=True, text=True, timeout=45).stdout


def check_target():
    if (adb("emu","avd","name").splitlines()[0] != "KidsPair"
            or adb("shell","getprop","ro.kernel.qemu").strip() != "1"
            or adb("shell","dpm","list-owners").strip() != "no owners"
            or re.findall(r"Accounts:\s*(\d+)",adb("shell","dumpsys","account")) != ["0"]
            or set(adb("shell","pm","list","packages","-3").splitlines()) !=
               {"package:"+p for p in (HOME, HOME+".test", AGENT, MARKER)}):
        raise RuntimeError("Expected an empty KidsPair emulator with only the four test APKs")


def observe(package, activity, protected, timeout=12):
    expected = package + "/" + package + "." + activity
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        state = adb("shell","dumpsys","window")
        windows = re.split(r"(?m)^\s*Window #\d+ Window\{",state)[1:]
        markers = [w for w in windows if "KidsWindowTestMarker}" in w.splitlines()[0]]
        focused = re.search(r"mCurrentFocus=Window\{[^\n]* "+re.escape(expected)+r"\}",state)
        app = [w for w in windows if expected+"}" in w.splitlines()[0]]
        visible = "false" if protected else "true"
        if (focused and markers and any("isVisible=true" in w and
                (not protected or ("HIDE_NON_SYSTEM_OVERLAY_WINDOWS" in w and
                                    re.search(r"\bSECURE\b",w))) for w in app)
                and all("isVisible="+visible in w and "Surface: shown="+visible in w
                        and (not protected or "mForceHideNonSystemOverlayWindow=true" in w)
                        for w in markers)):
            print("PASS",activity,"forced hidden" if protected else "marker visible",flush=True)
            return {w.split()[0] for w in markers}
        time.sleep(.2)
    raise RuntimeError("Expected window state not observed for "+activity)


def run():
    check_target()
    ops = ("shell","appops")
    initial = adb(*ops,"get",MARKER,"SYSTEM_ALERT_WINDOW")
    if "No operations" not in initial and "SYSTEM_ALERT_WINDOW: default" not in initial:
        raise RuntimeError("Use a fresh marker installation")
    try:
        adb(*ops,"set",MARKER,"SYSTEM_ALERT_WINDOW","allow")
        identities = []
        for package,activity in [(MARKER,"Marker"),(AGENT,"Main"),(HOME,"Home")]:
            adb("shell","am","start","-W","-n",package+"/."+activity)
            identities.append(observe(package,activity,package != MARKER))
        with ThreadPoolExecutor(max_workers=1) as pool:
            result = pool.submit(adb,"shell","am","instrument","-w","-e","class",
                                 HOME+".RecoveryWindowTest","-e","windowTest","disposable",
                                 HOME+".test/androidx.test.runner.AndroidJUnitRunner")
            identities.append(observe(HOME,"KioskBase",True,18))
            if "OK (1 test)" not in result.result():
                raise RuntimeError("Recovery launch failed")
        adb("shell","am","start","-W","--activity-reorder-to-front","-n",MARKER+"/.Marker")
        identities.append(observe(MARKER,"Marker",False))
        if not set.intersection(*identities):
            raise RuntimeError("No single marker survived the entire test")
        print("PASS same marker across all transitions")
    finally:
        adb(*ops,"set",MARKER,"SYSTEM_ALERT_WINDOW","default")
        adb("shell","am","force-stop",MARKER)
        if "allow" in adb(*ops,"get",MARKER,"SYSTEM_ALERT_WINDOW"):
            raise RuntimeError("Marker access still enabled")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--disposable",action="store_true",required=True)
    parser.parse_args()
    run()
