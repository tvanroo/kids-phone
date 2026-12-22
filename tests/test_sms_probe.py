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
