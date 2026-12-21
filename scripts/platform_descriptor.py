"""Create a Home Assistant import file from a verified pair of local Kids Phone APKs."""

import argparse
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
from tempfile import TemporaryDirectory

if __package__:
    from .package_preview import PackageError, require, sdk_tool
else:
    from package_preview import PackageError, require, sdk_tool


def inspect(path, module):
    # Verify and hash the same private snapshot even if the source is replaced.
    require(path.is_file() and not path.is_symlink(), "Expected a regular APK file")
    with TemporaryDirectory() as scratch:
        apk = Path(scratch) / (module + ".apk")
        shutil.copyfile(path, apk)
        report = sdk_tool("apksigner", "verify", "--print-certs", apk)
        signers = {value.lower() for value in re.findall(
            r"^(?:Signer #\d+|V[0-9.]+ Signer:) certificate SHA-256 digest: ([a-fA-F0-9]{64})$",
            report, re.M)}
        require(len(signers) == 1, "Expected one verified APK signer")
        lines = sdk_tool("aapt2", "dump", "badging", apk).splitlines()
        require(lines and lines[0].startswith("package: "), "Missing Android package metadata")
        fields = dict(re.findall(r"(\w+)='([^']*)'", lines[0]))
        require(fields.get("name") == "org.kidsphone." + module, "Unexpected Android app ID")
        require("split" not in fields, "Expected a standalone APK")
        require(fields.get("versionName", "").strip(), "Missing Android version name")
        code = int(fields["versionCode"])
        require(0 < code <= 2100000000, "Invalid Android version code")
        digest = hashlib.sha256()
        with apk.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        return (code, fields["versionName"], "application-debuggable" in lines,
                signers.pop()), digest.hexdigest()


def descriptor(agent, launcher):
    first, agent_hash = inspect(agent, "agent")
    second, launcher_hash = inspect(launcher, "launcher")
    require(first == second, "Mismatched version code, version name, debug mode or signer")
    return {"version": first[0], "agentSha256": agent_hash,
            "launcherSha256": launcher_hash, "signer": first[3]}


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("agent", "launcher", "output"):
        parser.add_argument(name, type=Path, metavar=name + (".json" if name == "output" else ".apk"))
    args = parser.parse_args(argv)
    try:
        data = descriptor(args.agent, args.launcher)
        with args.output.open("x", encoding="utf-8") as out:
            out.write(json.dumps(data, indent=2) + "\n")
    except FileExistsError:
        parser.error("Output already exists. Choose a new file.")
    except PackageError as exc:
        parser.error(str(exc))
    except (ValueError, OSError, KeyError, subprocess.SubprocessError):
        parser.error("Descriptor creation failed. Check the APKs, Android SDK and output directory.")


if __name__ == "__main__":
    main()
