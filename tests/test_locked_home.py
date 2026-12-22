"""Verify that every secure boot sample describes the owner and the right task."""
from types import SimpleNamespace

import pytest

from scripts import check_locked_home as probe


@pytest.mark.parametrize("change", [
    None,
    ("am get-current-user", "10"),
    ("am get-started-user-state 0", "RUNNING_UNLOCKED"),
    ("dumpsys window policy", "showing=true\nsecure=false"),
    ("dumpsys window policy", "showing=false\nsecure=true"),
    ("dumpsys activity activities", "mLockTaskModeState=LOCKED\nResumedActivity org.kidsphone.launcher/.Home "),
    ("dumpsys activity activities", "mLockTaskModeState=NONE\nResumedActivity other/.Home "),
    ("logcat -b crash -d", "Process: org.kidsphone.agent"),
])
def test_secure_boot_last_sample(monkeypatch, change):
    replies = {
        "emu avd name": "KidsPair\nOK",
        "getprop ro.kernel.qemu": "1",
        "getprop sys.boot_completed": "1",
        "dpm list-owners": "org.kidsphone.agent/.Admin",
        "am get-current-user": "0",
        "am get-started-user-state 0": "RUNNING_LOCKED",
        "dumpsys window policy": "showing=true\nsecure=true",
        "dumpsys activity activities": "mLockTaskModeState=NONE\nResumedActivity org.kidsphone.launcher/.Home t4",
        "logcat -b crash -d": "",
    }
    samples = 0

    def run(command, **kwargs):
        nonlocal samples
        assert command[:3] == ["adb", "-s", "emulator-5586"]
        key = " ".join(command[3:]).removeprefix("shell ")
        if key == "dumpsys activity activities":
            samples += 1
            if samples == 4 and change:
                replies.update([change])
        return SimpleNamespace(returncode=0, stdout=replies[key].encode())

    monkeypatch.setattr(probe.subprocess, "run", run)
    monkeypatch.setattr(probe.time, "sleep", lambda _: None)
    if change:
        with pytest.raises(RuntimeError):
            probe.check(5586, False, before_unlock=True)
    else:
        probe.check(5586, False, before_unlock=True)
    assert samples == 4
