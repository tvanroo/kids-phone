"""Read back locked Home and check the crash buffer after a disposable emulator reboot."""
import argparse
import subprocess
import time


def check(port, pilot):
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
        if "mLockTaskModeState=LOCKED" not in state or not any(
                "ResumedActivity" in line and namespace + ".launcher/.Home " in line
                for line in state.splitlines()):
            raise RuntimeError("Expected locked Launcher Home in the foreground")
        crashes = adb("logcat", "-b", "crash", "-d")
        if any("Process: " + namespace + "." + package in crashes
               for package in ("launcher", "agent")):
            raise RuntimeError("Kids Phone crash in emulator crash buffer")
    print("Locked Home observed four times with no Kids Phone crash in the buffer")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("port", type=int)
    parser.add_argument("--pilot", action="store_true")
    args = parser.parse_args()
    check(args.port, args.pilot)
