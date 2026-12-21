"""Offline PIN retry and session checks on one fresh, disposable KidsPair AVD."""
import argparse
import subprocess
import time

AGENT = "org.kidsphone.agent"


def require(condition, reason):
    if not condition:
        raise RuntimeError(reason)


def main(port, clock):
    serial = "emulator-" + str(port)
    run = str(time.monotonic_ns())

    def adb(*args):
        result = subprocess.run(["adb", "-s", serial, *args], capture_output=True, timeout=90)
        require(result.returncode == 0, "Disposable emulator operation failed")
        return result.stdout.decode(errors="replace").strip()

    def verify():
        require(adb("emu", "avd", "name").splitlines()[:1] == ["KidsPair"], "Expected KidsPair")
        require(adb("shell", "getprop", "ro.kernel.qemu") == "1", "Expected emulator")
        require(adb("shell", "getprop", "sys.boot_completed") == "1", "Expected completed boot")
        accounts = adb("shell", "dumpsys", "account").splitlines()
        require([s.strip() for s in accounts if s.strip().startswith("Accounts:")] == ["Accounts: 0"],
                "Expected no accounts")
        boot = adb("shell", "cat", "/proc/sys/kernel/random/boot_id")
        require(bool(boot), "Missing boot identity")
        return boot

    def phase(name):
        result = adb("shell", "am", "instrument", "-w", "-e", "class", AGENT + ".PinRestartTest",
                     "-e", "fixtureRun", run, "-e", "pinPhase", name,
                     AGENT + ".test/androidx.test.runner.AndroidJUnitRunner")
        require("OK (1 test)" in result, "PIN restart fixture failed at " + name)

    before = verify()
    phase("arm")
    phase("process")
    if clock:
        require(AGENT + "/.Admin" in adb("shell", "dpm", "list-owners"), "Expected disposable owner")
        require(verify() == before, "Unexpected boot change before clock check")
        phase("clock")
        print("PASS retry and active session through clock changes and restoration", flush=True)
    require(verify() == before, "Unexpected restart before reboot check")
    print("PASS local PIN duration and retry delay across fresh processes", flush=True)
    adb("reboot")
    for _ in range(120):
        time.sleep(2)
        try:
            if adb("shell", "getprop", "sys.boot_completed") == "1":
                if verify() != before:
                    break
        except RuntimeError:
            continue
    else:
        raise RuntimeError("KidsPair restart could not be verified")
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    phase("reboot")
    print("PASS parent session ended and retry delay survived verified emulator reboot")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", choices=(5586, 5588), type=int, required=True)
    parser.add_argument("--clock", action="store_true", help="Shift and restore time on the disposable owner emulator")
    args = parser.parse_args()
    main(args.port, args.clock)
