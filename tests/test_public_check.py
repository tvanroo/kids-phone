import os
from pathlib import Path
import subprocess
import sys

import pytest

from scripts.public_check import audit


@pytest.mark.parametrize("path,content", [
    ("config/.HA_RESTORE", b""), ("config/.HA_RESTORE_RESULT", b""),
    ("config/kids_phone_backup_hold", b""), ("kids_phone_restore", b""),
    ("kids_phone.household.old", b""), ("lab/backups/test", b""),
    ("snapshot.tar", b""), ("homeassistant.tar.gz", b""), ("core.tgz", b""),
    (".env", b""), ("app.jks", b""), ("sample.md", b"\x00"),
    ("demo.txt", b"ghp" + b"_" + b"A"*32),
    ("demo.txt", b"+1" + b"2025550100"),
    ("demo.txt", b"name@" + b"invalid.test"),
    ("demo.txt", b"/Users" + b"/demo/repo"),
    ("demo.txt", b"192.168." + b"0.1"),
])
def test_block(path, content):
    assert audit(path, content)


def test_staged_and_outgoing(tmp_path):
    script = str(Path(__file__).resolve().parents[1] / "scripts/public_check.py")
    env = {k:v for k,v in os.environ.items() if not k.startswith("GIT_")}
    env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1")
    def run(*args, data="", expected=0):
        proc = subprocess.run(args, cwd=tmp_path, capture_output=True, text=True, env=env, input=data)
        assert proc.returncode == expected
        return proc.stdout.strip()

    run("git","init","-q","-b","main")
    run("git","config","user.name","Fixture")
    run("git","config","user.email","fixture@users.noreply.github.com")
    file = tmp_path/"sample.txt"
    file.write_text("public")
    run(sys.executable,script,"--message",str(file))
    run("git","config","user.email","fixture@"+"invalid.test")
    run(sys.executable,script,"--message",str(file),expected=1)
    run("git","config","user.email","fixture@users.noreply.github.com")
    run("git","add","sample.txt")
    run(sys.executable,script)
    def push(expected):
        oid = run("git","rev-parse","HEAD")
        run(sys.executable,script,"--push",data=f"refs/heads/main {oid} refs/heads/main {'0'*40}\n",expected=expected)
    run("git","commit","-qm","Safe")
    push(0)
    file.write_text("hidden@"+"invalid.test")
    run("git","add","sample.txt")
    file.write_text("public")
    result = run(sys.executable,script,expected=1)
    assert "hidden" not in result
    run("git","commit","-qm","Unsafe intermediate commit")
    run("git","commit","-qam","Restore")
    push(1)


def test_only_reviewed_icon_allowed():
    path = "custom_components/kids_phone/brand/icon.png"
    icon = (Path(__file__).resolve().parents[1]/path).read_bytes()
    assert audit(path,icon) is None
    assert audit(path,icon+b"changed")
    assert audit("screenshot.png",icon)
