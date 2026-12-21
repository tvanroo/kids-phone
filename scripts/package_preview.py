"""Build or verify an emulator-only bundle from local Gradle debug outputs."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import re
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo

if __package__:
    from .public_check import audit
else:
    from public_check import audit

ROOT = Path(__file__).resolve().parents[1]
COMPONENT = Path("custom_components/kids_phone")
FILES = ("__init__.py", "accounts.py", "backup.py", "config_flow.py", "manifest.json", "panel.js",
         "policy.py", "repair.py", "restore.py", "switches.py", "rewards.py", "pauses.py", "directory.py", "services.yaml", "strings.json", "translations/en.json")
ICON = "brand/icon.png"
MODULES = ("agent", "launcher")
CHECKSUMS = "SHA256SUMS"


class PackageError(ValueError):
    pass


def require(ok, reason):
    if not ok:
        raise PackageError(reason)


def integration(root):
    folder = root / COMPONENT
    files = set(FILES)
    if (folder / ICON).exists():
        files.add(ICON)
    actual = {p.relative_to(folder).as_posix() for p in folder.rglob("*")
              if p.is_file() and p.suffix in {".py", ".js", ".json", ".png", ".yaml"}}
    require(actual == files, "Review the integration file list before packaging")
    data = io.BytesIO()
    with ZipFile(data, "w") as archive:
        for name in sorted(files):
            path = folder / name
            require(path.resolve() == path.absolute(), "Unexpected link in package")
            body = path.read_bytes()
            if name == ICON:
                require(audit(str(COMPONENT / name),body) is None and body.startswith(b"\x89PNG\r\n\x1a\n") and
                        subprocess.run(["git", "diff", "--quiet", "--", str(COMPONENT / name)],
                                       cwd=root).returncode == 0 and
                        subprocess.run(["git", "ls-files", "--error-unmatch", str(COMPONENT / name)],
                                       cwd=root, capture_output=True).returncode == 0,
                        "Brand icon must match the reviewed Git index")
            else:
                require(audit(str(COMPONENT / name), body) is None, "Public content check failed")
                body.decode("utf-8")
            if name.endswith(".json"):
                config = json.loads(body)
                if name == "manifest.json":
                    version = config["version"]
                    require(re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version), "Bad version")
                    require(config["domain"] == "kids_phone" and all(config.get(key) for key in
                            ("name","codeowners","documentation","issue_tracker")), "Incomplete manifest")
            if name.endswith(".py"):
                compile(body, name, "exec")
            entry = ZipInfo(name)
            entry.create_system = 3
            entry.external_attr = 0o100644 << 16
            archive.writestr(entry, body)
    return version, data.getvalue()


def sdk_tool(command, *args):
    sdk = Path(os.environ["ANDROID_HOME"]) / "build-tools" / "37.0.0"
    proc = subprocess.run([sdk / command, *args], capture_output=True, timeout=90)
    require(proc.returncode == 0, f"{command} failed")
    return proc.stdout.decode("utf-8")


def inspect_apk(path, module, version):
    badging = sdk_tool("aapt2", "dump", "badging", path)
    fields = dict(re.findall(r"(\w+)='([^']*)'", badging.splitlines()[0]))
    require(fields.get("name") == "org.kidsphone." + module, "Unexpected Android app ID")
    require(fields.get("versionName") == version + "-dev", "Incompatible preview versions")
    require("application-debuggable" in badging.splitlines(), "Expected a debug APK")
    code = int(fields["versionCode"])
    require(code > 0, "Invalid Android version code")
    report = sdk_tool("apksigner", "verify", "--print-certs", path)
    signatures = re.findall(r"^(?:Signer #\d+|V[0-9.]+ Signer:) certificate SHA-256 digest: ([a-fA-F0-9]{64})$", report, re.M)
    require(len(set(signatures)) == 1, "Expected one valid APK signer")
    return code, signatures[0]


def check_pair(folder, names, version):
    identities = [inspect_apk(folder / names[m], m, version) for m in MODULES]
    require(identities[0] == identities[1], "APK signer or version code mismatch")


def sums(folder, names):
    return "".join(f"{hashlib.sha256((folder/name).read_bytes()).hexdigest()}  {name}\n"
                   for name in sorted(names)).encode("ascii")


def filenames(version):
    return {m: f"kids-phone-{m}-{version}-dev.apk" for m in MODULES} | {
        "integration": f"kids_phone-{version}.zip"
    }


def verify(folder, version, archive):
    names = filenames(version)
    require({p.name for p in folder.iterdir()} == {*names.values(), CHECKSUMS},
            "Unexpected package contents")
    require(all(p.is_file() and not p.is_symlink() for p in folder.iterdir()), "Unsafe package entry")
    require((folder / CHECKSUMS).read_bytes() == sums(folder, names.values()), "Checksum mismatch")
    require((folder / names["integration"]).read_bytes() == archive, "Integration differs from source")
    check_pair(folder, names, version)


def package(root):
    version, archive = integration(root)
    names = filenames(version)
    dest = root / ".lab" / "packages" / (version + "-dev")
    dest.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(dir=dest) as tmp:
        folder = Path(tmp)
        for module in MODULES:
            source = root / "android" / module / "build/outputs/apk/debug" / (module + "-debug.apk")
            require(source.resolve() == source.absolute(), "Unexpected APK symlink")
            (folder / names[module]).write_bytes(source.read_bytes())
        (folder / names["integration"]).write_bytes(archive)
        checksums = sums(folder, names.values())
        (folder / CHECKSUMS).write_bytes(checksums)
        verify(folder, version, archive)
        final = dest / hashlib.sha256(checksums).hexdigest()[:16]
        if final.exists():
            verify(final, version, archive)
        else:
            folder.rename(final)
    return final


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--verify", type=Path, metavar="FOLDER")
    args = parser.parse_args()
    try:
        if args.verify:
            verify(args.verify, *integration(ROOT))
            print("Preview contents and paired signatures verified")
        else:
            print(package(ROOT).relative_to(ROOT))
    except PackageError as exc:
        parser.error(str(exc))
    except (ValueError, OSError, KeyError, SyntaxError, subprocess.SubprocessError):
        parser.error("Preview verification failed. Check source, SDK, Gradle outputs and package files.")
