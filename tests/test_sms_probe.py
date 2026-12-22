"""Check the emulator observer fails on unread rows and short-lived new alerts."""
from types import SimpleNamespace

import pytest

from scripts import check_sms_role as probe


def observe(monkeypatch, rows, notifications):
    clock = iter(i / 4 for i in range(200))
    monkeypatch.setattr(probe, "time", SimpleNamespace(monotonic=lambda: next(clock), sleep=lambda _: None))
    samples = iter(notifications)

    def emulate(*args):
        if args == ("shell", "cmd", "notification", "list"):
            return next(samples, "")
        if args[:3] == ("emu", "sms", "send"):
            return "OK"
        assert args[0] == "shell" and "--projection _id:read:seen" in args[1]
        return rows

    monkeypatch.setattr(probe, "adb", emulate)
    probe.silent_delivery("synthetic", "Fixture")


ROW = "Row: 0 _id=1, read=1, seen=1"
BASE = "-1|android|55|null|1000"


def test_existing_alert_and_single_seen_row(monkeypatch):
    observe(monkeypatch, ROW, [BASE] * 50)


@pytest.mark.parametrize("rows", ["", ROW + "\n" + ROW, ROW.replace("read=1", "read=0"),
                                  ROW.replace("seen=1", "seen=0")])
def test_reject_incomplete_retention(monkeypatch, rows):
    with pytest.raises(RuntimeError):
        observe(monkeypatch, rows, [])


def test_reject_new_alert_and_invalid_observer(monkeypatch):
    with pytest.raises(RuntimeError, match="New active notification"):
        observe(monkeypatch, ROW, [BASE, BASE, BASE + "\n0|fixture|1|null|1001"])
    with pytest.raises(RuntimeError, match="notification list format"):
        observe(monkeypatch, ROW, ["Unknown command"])


@pytest.mark.parametrize("source,label", [
    ("com.google.android.apps.messaging", "Google Messages"),
    (probe.LAUNCHER, "Launcher"),
    (probe.AGENT, "Agent"),
    ("other.private.app", "another app"),
])
def test_failure_identifies_source_without_exposing_notification_keys(monkeypatch, source, label):
    with pytest.raises(RuntimeError) as error:
        observe(monkeypatch, ROW, [BASE, f"0|{source}|1|privateTag|1001"])
    assert str(error.value) == "New active notification during restricted delivery from " + label


@pytest.mark.parametrize("field,value,reason", [
    ("avd", "Different", "KidsPair"),
    ("qemu", "0", "emulator"),
    ("accounts", "Accounts: 1", "accounts"),
    ("owners", "no owners", "Device Owner"),
    ("owners", "org.kidsphone.agent/.Admin,ProfileOwner", "Device Owner"),
    ("rows", "Row: 0 type=1", "empty"),
    ("cache", "managed-sms-ready", "previous"),
    ("cache", "managed-sms-done", "previous"),
])
def test_managed_probe_refuses_unsafe_setup_before_role_change(monkeypatch, field, value, reason):
    values=dict(avd="KidsPair", qemu="1", accounts="Accounts: 0",
                owners="org.kidsphone.agent/.Admin,DeviceOwner",
                rows="No result found.", cache="")
    values[field]=value
    reads={
        ("emu","avd","name"): "avd",
        ("shell","getprop","ro.kernel.qemu"): "qemu",
        ("shell","dumpsys","account"): "accounts",
        ("shell","dpm","list-owners"): "owners",
        ("shell","content","query","--uri","content://sms","--projection","type"): "rows",
        ("shell","run-as",probe.AGENT,"ls","cache"): "cache",
    }
    monkeypatch.setattr(probe,"adb",lambda *args:values[reads[args]])
    with pytest.raises(RuntimeError,match=reason):
        probe.main(managed=True)


def test_managed_restart_requires_new_boot_and_existing_home(monkeypatch):
    from scripts import check_locked_home

    boot=iter(["a"*36,"a"*36,"b"*36])
    events=[]
    clock=iter(range(100))
    monkeypatch.setattr(probe,"time",SimpleNamespace(monotonic=lambda:next(clock),sleep=lambda _:None))
    monkeypatch.setattr(check_locked_home,"check",lambda port,pilot:events.append(("locked",port,pilot)))
    monkeypatch.setattr(probe,"SERIAL","emulator-5590")
    monkeypatch.setattr(probe,"sms_holder",lambda:probe.LAUNCHER)
    monkeypatch.setattr(probe,"tap_messages",lambda nodes:events.append("tap"))
    monkeypatch.setattr(probe,"screen",lambda *labels,**kwargs:events.append(labels[0]))

    def emulate(*args):
        if args==("reboot",):
            events.append("reboot")
            return ""
        if args==("shell","cat","/proc/sys/kernel/random/boot_id"):
            events.append("boot")
            return next(boot)
        if args==("shell","getprop","sys.boot_completed"):
            return "1"
        if args==("shell","getprop","ro.build.version.sdk"):
            return "36"
        if args==("shell","wm","dismiss-keyguard"):
            return ""
        if args[:3]==("shell","content","query"):
            return "Row: 0 type=1, read=1, seen=1\nRow: 1 type=1, read=1, seen=1"
        if args[:3]==("emu","sms","send"):
            events.append("delivery")
            return "OK"
        if args==("shell","dumpsys","activity","activities"):
            return "mLockTaskModeState=LOCKED"
        raise AssertionError("Unexpected operation during direct-boot verification")

    monkeypatch.setattr(probe,"adb",emulate)
    probe.managed_restart()
    assert events==["boot","reboot","boot","boot",("locked",5590,False),"KIDS PHONE","tap",
                    "Nothing to show","delivery","KIDS PHONE"]


@pytest.mark.parametrize("locked,package,message,allowed", [
    (True,"android","Settings is not available right now.",True),
    (False,"android","Settings is not available right now.",False),
    (True,"other","Settings is not available right now.",False),
    (True,"android","Another app is not available right now.",False),
])
def test_acknowledges_only_exact_locked_settings_notice(monkeypatch,locked,package,message,allowed):
    taps=[]
    def emulate(*args):
        if args==("shell","dumpsys","activity","activities"):
            mode="LOCKED" if locked else "NONE"
            return f"mLockTaskModeState={mode}\nmResumedActivity android/com.android.internal.app.BlockedAppActivity t9"
        if args==("exec-out","uiautomator","dump","/dev/tty"):
            return f"""<hierarchy>
            <node package="android" resource-id="android:id/alertTitle" text="App is not available"/>
            <node package="android" resource-id="android:id/message" text="{message}"/>
            <node package="{package}" resource-id="android:id/button1" text="OK" bounds="[10,20][30,40]"/>
            </hierarchy>"""
        taps.append(args)
    monkeypatch.setattr(probe,"adb",emulate)
    if allowed:
        probe.dismiss_blocked_settings()
        assert taps==[("shell","input","tap","20","30")]
    else:
        with pytest.raises(RuntimeError):
            probe.dismiss_blocked_settings()
        assert not taps
