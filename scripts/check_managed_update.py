"""Exercise interrupted debug replacements on a disposable KidsPair owner emulator."""
import hashlib
from pathlib import Path
import subprocess

from check_alarm_recovery import AGENT, HOME, SERIAL, adb, foreground, phase, require


def installed(module):
    path = adb("shell", "pm", "path", "org.kidsphone." + module).removeprefix("package:")
    require(path.startswith("/data/app/") and path.endswith("/base.apk"), "Expected one debug APK")
    return adb("shell", "sha256sum", path).split()[0]


def main():
    require(adb("emu", "avd", "name").splitlines()[0] == "KidsPair", "Expected KidsPair")
    require(adb("shell", "getprop", "ro.kernel.qemu") == "1", "Use an emulator")
    accounts = adb("shell", "dumpsys", "account").splitlines()
    require([s.strip() for s in accounts if s.strip().startswith("Accounts:")] == ["Accounts: 0"],
            "Use a fresh emulator without accounts")
    require(AGENT + "/.Admin" in adb("shell", "dpm", "list-owners"), "Expected disposable owner")
    root = Path(__file__).resolve().parents[1] / "android"
    modules = ("launcher", "agent")
    apks = {m: root / m / "build/outputs/apk/debug" / f"{m}-debug.apk" for m in modules}
    expected = {m: hashlib.sha256(path.read_bytes()).hexdigest() for m, path in apks.items()}
    before = {m: installed(m) for m in modules}
    require(before["agent"] != expected["agent"], "Start with the earlier Agent build")

    # Start with an unrelated parent screen behind the locked task.
    adb("shell", "am", "start", "-W", "-a", "android.settings.SETTINGS")
    foreground("com.android.settings/", 6, parent=True)
    phase("arm", 150)
    foreground(HOME, 10, starting=True)
    for module in modules:
        result = subprocess.run(["adb", "-s", SERIAL, "install", "-r", str(apks[module])],
                                capture_output=True, timeout=45)
        require(result.returncode and b"User restriction prevents installing" in result.stderr + result.stdout,
                "Expected Android to deny the debug replacement in kids mode")
        require(installed(module) == before[module], "Unexpected package change")
        foreground(HOME, 5)
    phase("recovered")
    print("PASS Android rejected both installs in kids mode and retained locked Home")

    phase("parent")
    adb("shell", "am", "start", "-a", "android.settings.SETTINGS")
    foreground("com.android.settings/", 6, parent=True)
    for module in modules:
        require("Success" in adb("install", "-r", str(apks[module])), "Debug replacement failed")
        require(installed(module) == expected[module], "Installed file differs from candidate")
        if module == "launcher":
            require(installed("agent") == before["agent"], "Agent changed with Launcher")
            foreground("com.android.settings/", 5, parent=True)
        else:
            # Observe the system before instrumentation can restart the Agent.
            foreground(HOME, 10, starting=True)
    phase("recovered")
    print("PASS verified both files, automatic relock, dialer permission and supervised release")


if __name__ == "__main__":
    main()
