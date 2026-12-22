"""Read back locked Home and check the crash buffer after a disposable emulator reboot."""
import argparse
import subprocess
import time


def check(port, pilot, before_unlock=False):
    namespace = "org.kidsphone.pilot" if pilot else "org.kidsphone"

    def adb(*args):
        result = subprocess.run(["adb", "-s", f"emulator-{port}", *args],
                                capture_output=True, timeout=20)
        if result.returncode:
            raise RuntimeError("Emulator readback failed")
        return result.stdout.decode(errors="replace").strip()

    if (adb("emu", "avd", "name").splitlines()[:1] != ["KidsPair"] or
            adb("shell", "getprop", "ro.kernel.qemu") != "1" or
            adb("shell", "getprop", "sys.boot_completed") != "1" or
            namespace + ".agent/.Admin" not in adb("shell", "dpm", "list-owners")):
        raise RuntimeError("Expected a booted KidsPair emulator with the matching Device Owner")

    for sample in range(4):
        if sample:
            time.sleep(1)
        state = adb("shell", "dumpsys", "activity", "activities")
        if before_unlock:
            policy = adb("shell", "dumpsys", "window", "policy")
            fields = {line.strip() for line in policy.splitlines()}
            if (adb("shell", "am", "get-current-user") != "0" or
                    adb("shell", "am", "get-started-user-state", "0") != "RUNNING_LOCKED" or
                    not {"showing=true", "secure=true"} <= fields):
                raise RuntimeError("Expected secure keyguard before first unlock")
        mode = "NONE" if before_unlock else "LOCKED"
        if "mLockTaskModeState=" + mode not in state or not any(
                "ResumedActivity" in line and namespace + ".launcher/.Home " in line
                for line in state.splitlines()):
            raise RuntimeError("Expected Launcher Home with lock task mode " + mode)
        crashes = adb("logcat", "-b", "crash", "-d")
        if any("Process: " + namespace + "." + package in crashes
               for package in ("launcher", "agent")):
            raise RuntimeError("Kids Phone crash in emulator crash buffer")
    if before_unlock:
        print("Secure keyguard over Home before first unlock, lock task inactive in all four samples")
    else:
        print("Locked Home observed four times with no Kids Phone crash in the buffer")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int)
    parser.add_argument("--pilot", action="store_true")
    parser.add_argument("--before-unlock", action="store_true",
                        help="Require a secure, still locked Android user after reboot")
    args = parser.parse_args()
    check(args.port, args.pilot, args.before_unlock)
