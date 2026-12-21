"""Exercise the offline APK descriptor CLI without requiring an installed Android SDK."""

import hashlib
import json

import pytest

from scripts import platform_descriptor as cli


@pytest.fixture
def pair(tmp_path, monkeypatch):
    files = [tmp_path / name for name in ("agent.apk", "launcher.apk", "output.json")]
    files[0].write_bytes(b"first")
    files[1].write_bytes(b"second")
    records = {}
    for role in ("agent", "launcher"):
        records[role] = {
            "package": "org.kidsphone." + role, "version": 2, "name": "1.2.3",
            "debug": False, "signers": ["A" * 64], "split": False,
        }

    def tool(command, *args):
        *flags, apk = args
        item = records[apk.stem]
        if command == "apksigner":
            assert flags == ["verify", "--print-certs"]
            if item.get("invalid"):
                raise cli.PackageError("Signature verification failed")
            return "".join("V2 Signer: certificate SHA-256 digest: " + value + "\n"
                           for value in item["signers"])
        assert command == "aapt2" and flags == ["dump", "badging"]
        header = "package: name='{package}' versionCode='{version}' versionName='{name}'".format(**item)
        if item["split"]:
            header += " split='config'"
        return header + ("\napplication-debuggable\n" if item["debug"] else "\n")

    monkeypatch.setattr(cli, "sdk_tool", tool)
    return records, list(map(str, files)), files[-1]


@pytest.mark.parametrize("debug", [True, False])
def test_exact_descriptor_and_no_overwrite(pair, debug, capsys):
    records, args, output = pair
    for row in records.values():
        row["debug"] = debug
    cli.main(args)
    assert json.loads(output.read_text()) == {
        "version": 2, "agentSha256": hashlib.sha256(b"first").hexdigest(),
        "launcherSha256": hashlib.sha256(b"second").hexdigest(), "signer": "a" * 64,
    }
    output.write_text("preserve")
    with pytest.raises(SystemExit):
        cli.main(args)
    assert output.read_text() == "preserve"
    assert "already exists" in capsys.readouterr().err


@pytest.mark.parametrize("change", [
    {"package": "org.example.unrelated"}, {"version": 3}, {"version": 0}, {"name": ""},
    {"name": "1.2.4"}, {"debug": True}, {"signers": ["b"*64]}, {"signers": []},
    {"signers": ["a"*64, "b"*64]}, {"invalid": True}, {"split": True},
])
def test_reject_bad_pair_before_writing(pair, change):
    records, args, output = pair
    records["launcher"].update(change)
    with pytest.raises(SystemExit):
        cli.main(args)
    assert not output.exists()


def test_wrong_agent(pair):
    records, args, output = pair
    records["agent"]["package"] = "org.kidsphone.launcher"
    with pytest.raises(SystemExit):
        cli.main(args)
    assert not output.exists()


def test_matching_version_codes_above_server_limit(pair):
    records, args, output = pair
    for row in records.values():
        row["version"] = 2100000001
    with pytest.raises(SystemExit):
        cli.main(args)
    assert not output.exists()
