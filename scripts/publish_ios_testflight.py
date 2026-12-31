#!/usr/bin/env python3
"""Archive, verify, and upload Family Phone iOS builds to TestFlight via App Store Connect API.

Environment variables (values are never logged or printed):
  CARDBOX_APP_STORE_CONNECT_ISSUER_ID
  CARDBOX_APP_STORE_CONNECT_KEY_ID
  CARDBOX_APP_STORE_CONNECT_PRIVATE_KEY
  CARDBOX_APPLE_TEAM_ID (optional, defaults to J997PDPCC4)

Modes:
  --check                  Verify env readiness and query ASC app/bundleId records without building.
  --archive-only           Build icon + project, archive Release .xcarchive, and verify contents.
  --out-dir <path>         Directory for generated .xcarchive / ExportOptions.plist / export output.
  --build-number <int|auto> Build number (default: auto; queries ASC builds when app exists).
"""
from __future__ import annotations

import argparse
import base64
import json
import os
import plistlib
import struct
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

APP_NAME = "Family Phone"
SCHEME_NAME = "FamilyPhone"
BUNDLE_ID = "app.familyphone"
DEFAULT_TEAM_ID = "J997PDPCC4"
DEFAULT_MARKETING_VERSION = "1.0"
ASC_API_BASE = "https://api.appstoreconnect.apple.com"


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _der_to_jose_es256(der_sig: bytes) -> bytes:
    """Convert an ASN.1 DER ECDSA signature into raw 64-byte (R||S) format for JWS ES256."""
    if len(der_sig) < 8 or der_sig[0] != 0x30:
        raise ValueError("Invalid DER ECDSA signature")
    idx = 2
    if der_sig[1] & 0x80:
        len_bytes = der_sig[1] & 0x7F
        idx = 2 + len_bytes
    if der_sig[idx] != 0x02:
        raise ValueError("Invalid DER integer for R")
    r_len = der_sig[idx + 1]
    r = der_sig[idx + 2 : idx + 2 + r_len]
    idx = idx + 2 + r_len
    if der_sig[idx] != 0x02:
        raise ValueError("Invalid DER integer for S")
    s_len = der_sig[idx + 1]
    s = der_sig[idx + 2 : idx + 2 + s_len]
    r = r.lstrip(b"\x00").rjust(32, b"\x00")
    s = s.lstrip(b"\x00").rjust(32, b"\x00")
    if len(r) != 32 or len(s) != 32:
        raise ValueError("Unexpected ECDSA P-256 coordinate length")
    return r + s


def _normalize_p8(raw: str) -> bytes:
    text = raw.strip()
    if "\\n" in text and "\n" not in text:
        text = text.replace("\\n", "\n")
    if "BEGIN " not in text:
        # Support base64-encoded PEM payloads without logging them
        try:
            decoded = base64.b64decode(text, validate=True).decode("utf-8")
            if "BEGIN " in decoded:
                text = decoded.strip()
        except Exception:
            pass
    if not text.endswith("\n"):
        text += "\n"
    return text.encode("utf-8")


def _write_temp_p8(pem_bytes: bytes) -> Path:
    fd, path_str = tempfile.mkstemp(prefix="asc_auth_", suffix=".p8")
    try:
        os.fchmod(fd, 0o600)
        os.write(fd, pem_bytes)
    finally:
        os.close(fd)
    return Path(path_str)


def _make_asc_jwt(issuer_id: str, key_id: str, p8_path: Path) -> str:
    now = int(time.time())
    header = {"alg": "ES256", "kid": key_id, "typ": "JWT"}
    payload = {"iss": issuer_id, "iat": now, "exp": now + 900, "aud": "appstoreconnect-v1"}
    signing_input = (
        f"{_b64url(json.dumps(header, separators=(',', ':')).encode('utf-8'))}."
        f"{_b64url(json.dumps(payload, separators=(',', ':')).encode('utf-8'))}"
    ).encode("ascii")
    proc = subprocess.run(
        ["openssl", "dgst", "-sha256", "-sign", str(p8_path)],
        input=signing_input,
        capture_output=True,
        check=False,
    )
    if proc.returncode != 0:
        raise RuntimeError("Failed to sign App Store Connect API JWT with openssl")
    sig = _der_to_jose_es256(proc.stdout)
    return f"{signing_input.decode('ascii')}.{_b64url(sig)}"


def _asc_get(path: str, jwt_value: str) -> dict:
    url = f"{ASC_API_BASE}{path}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": f"Bearer {jwt_value}",
            "Accept": "application/json",
        },
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")[:400]
        raise RuntimeError(f"ASC GET {path} failed with HTTP {exc.code}: {body}") from exc


def _query_asc_status(jwt_value: str) -> dict:
    q_bid = urllib.parse.quote(BUNDLE_ID, safe="")
    apps_resp = _asc_get(f"/v1/apps?filter[bundleId]={q_bid}", jwt_value)
    bundle_resp = _asc_get(f"/v1/bundleIds?filter[identifier]={q_bid}", jwt_value)

    app_data = apps_resp.get("data") or []
    bundle_data = bundle_resp.get("data") or []

    app_record = app_data[0] if app_data else None
    bundle_record = bundle_data[0] if bundle_data else None

    latest_build = 0
    if app_record:
        app_id = app_record["id"]
        try:
            builds_resp = _asc_get(f"/v1/builds?filter[app]={urllib.parse.quote(app_id, safe='')}&limit=50", jwt_value)
            for item in builds_resp.get("data") or []:
                ver = (item.get("attributes") or {}).get("version")
                if ver is not None and str(ver).isdigit():
                    latest_build = max(latest_build, int(ver))
        except RuntimeError:
            pass

    return {
        "appExists": app_record is not None,
        "appId": app_record["id"] if app_record else None,
        "appName": ((app_record or {}).get("attributes") or {}).get("name"),
        "bundleIdRegistered": bundle_record is not None,
        "bundleIdResourceId": bundle_record["id"] if bundle_record else None,
        "latestBuildNumber": latest_build,
    }


def _load_env_creds() -> dict:
    issuer_id = os.environ.get("CARDBOX_APP_STORE_CONNECT_ISSUER_ID", "").strip()
    key_id = os.environ.get("CARDBOX_APP_STORE_CONNECT_KEY_ID", "").strip()
    priv_raw = os.environ.get("CARDBOX_APP_STORE_CONNECT_PRIVATE_KEY", "")
    team_id = os.environ.get("CARDBOX_APPLE_TEAM_ID", "").strip() or DEFAULT_TEAM_ID
    present = bool(issuer_id and key_id and priv_raw.strip())
    return {
        "present": present,
        "issuerId": issuer_id,
        "keyId": key_id,
        "privateKeyRaw": priv_raw,
        "teamId": team_id,
    }


def _run_generator_scripts(repo_root: Path) -> None:
    scripts_dir = repo_root / "scripts"
    for name in ("build_ios_icon.py", "generate_ios_project.py"):
        proc = subprocess.run(
            [sys.executable, str(scripts_dir / name)],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            check=False,
        )
        if proc.returncode != 0:
            raise RuntimeError(f"{name} failed: {proc.stderr.strip() or proc.stdout.strip()}")


def _verify_png_rgb_1024(path: Path) -> bool:
    if not path.is_file():
        return False
    data = path.read_bytes()
    if len(data) < 26 or data[:8] != b"\x89PNG\r\n\x1a\n":
        return False
    w, h, bit_depth, color_type = struct.unpack(">IIBB", data[16:26])
    return (w, h, bit_depth, color_type) == (1024, 1024, 8, 2)


def _verify_xcarchive(xcarchive_path: Path, repo_root: Path, expected_marketing_version: str) -> dict:
    app_plist_path = xcarchive_path / "Products" / "Applications" / f"{SCHEME_NAME}.app" / "Info.plist"
    if not app_plist_path.is_file():
        raise RuntimeError(f"Missing embedded app Info.plist at {app_plist_path}")
    info = plistlib.loads(app_plist_path.read_bytes())

    errors: list[str] = []
    bundle_id = info.get("CFBundleIdentifier")
    short_ver = info.get("CFBundleShortVersionString")
    build_ver = info.get("CFBundleVersion")
    non_exempt = info.get("ITSAppUsesNonExemptEncryption")

    if bundle_id != BUNDLE_ID:
        errors.append(f"Expected CFBundleIdentifier={BUNDLE_ID}, got {bundle_id!r}")
    if short_ver != expected_marketing_version:
        errors.append(f"Expected CFBundleShortVersionString={expected_marketing_version}, got {short_ver!r}")
    if non_exempt is not False:
        errors.append(f"Expected ITSAppUsesNonExemptEncryption=False, got {non_exempt!r}")

    location_keys = sorted(k for k in info.keys() if k.startswith("NSLocation"))
    if location_keys:
        errors.append(f"Unexpected location usage keys in parent-only app Info.plist: {location_keys}")

    source_icon = repo_root / "ios" / "FamilyPhone" / "Assets.xcassets" / "AppIcon.appiconset" / "AppIcon-1024.png"
    source_icon_ok = _verify_png_rgb_1024(source_icon)
    if not source_icon_ok:
        errors.append("Source AppIcon-1024.png missing or not 1024x1024 opaque RGB")

    app_dir = app_plist_path.parent
    compiled_icon_files = sorted(p.name for p in app_dir.glob("AppIcon*.png"))
    has_assets_car = (app_dir / "Assets.car").is_file()
    if not compiled_icon_files and not has_assets_car:
        errors.append("No compiled AppIcon PNG or Assets.car found inside .app bundle")

    if errors:
        raise RuntimeError("Archive verification failed:\n- " + "\n- ".join(errors))

    return {
        "bundleId": bundle_id,
        "marketingVersion": short_ver,
        "buildNumber": build_ver,
        "itsAppUsesNonExemptEncryption": non_exempt,
        "locationUsageKeys": location_keys,
        "sourceIcon1024RgbOpaque": source_icon_ok,
        "compiledIcons": compiled_icon_files,
        "hasAssetsCar": has_assets_car,
    }


def _new_app_instructions() -> dict:
    return {
        "platforms": ["iOS"],
        "name": APP_NAME,
        "primaryLanguage": "English (U.S.)",
        "bundleId": BUNDLE_ID,
        "sku": "app-familyphone-ios",
        "userAccess": "Full Access",
    }


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description="Archive and publish Family Phone iOS to TestFlight.")
    parser.add_argument("--check", action="store_true", help="Check ASC credentials and app/bundleId status only.")
    parser.add_argument("--archive-only", action="store_true", help="Archive and verify without uploading.")
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=repo_root / "ios" / "build",
        help="Output directory for xcarchive and export artifacts.",
    )
    parser.add_argument(
        "--build-number",
        default="auto",
        help="Explicit integer build number or 'auto' to increment past latest ASC build.",
    )
    parser.add_argument(
        "--marketing-version",
        default=DEFAULT_MARKETING_VERSION,
        help="Marketing version (default: 1.0; never 0.1.0).",
    )
    parser.add_argument(
        "--use-xcode-account",
        action="store_true",
        help="Skip ASC API key flags on xcodebuild -exportArchive so Xcode's signed-in Apple Account handles cloud distribution signing.",
    )
    args = parser.parse_args()

    marketing_version = str(args.marketing_version).strip()
    if not marketing_version or marketing_version == "0.1.0":
        print(json.dumps({"status": "error", "error": "Invalid marketing version; never publish under 0.1.0."}, indent=2))
        return 2

    if args.build_number != "auto" and not str(args.build_number).isdigit():
        print(json.dumps({"status": "error", "error": "--build-number must be an integer or 'auto'."}, indent=2))
        return 2

    creds = _load_env_creds()
    p8_path: Path | None = None
    try:
        asc_status: dict | None = None
        if creds["present"]:
            pem_bytes = _normalize_p8(creds["privateKeyRaw"])
            p8_path = _write_temp_p8(pem_bytes)
            jwt_value = _make_asc_jwt(creds["issuerId"], creds["keyId"], p8_path)
            asc_status = _query_asc_status(jwt_value)

        if args.check:
            report = {
                "status": "checked",
                "bundleId": BUNDLE_ID,
                "teamId": creds["teamId"],
                "marketingVersion": marketing_version,
                "credentialsConfigured": creds["present"],
                "envVarsPresent": {
                    "CARDBOX_APP_STORE_CONNECT_ISSUER_ID": bool(creds["issuerId"]),
                    "CARDBOX_APP_STORE_CONNECT_KEY_ID": bool(creds["keyId"]),
                    "CARDBOX_APP_STORE_CONNECT_PRIVATE_KEY": bool(creds["privateKeyRaw"].strip()),
                    "CARDBOX_APPLE_TEAM_ID": bool(os.environ.get("CARDBOX_APPLE_TEAM_ID", "").strip()),
                },
                "asc": asc_status,
            }
            if asc_status is not None and not asc_status["appExists"]:
                report["appStoreConnectNewApp"] = _new_app_instructions()
            print(json.dumps(report, indent=2))
            return 0

        if not args.archive_only and not creds["present"]:
            print(
                json.dumps(
                    {
                        "status": "error",
                        "error": "App Store Connect credentials are required unless --archive-only is specified.",
                    },
                    indent=2,
                )
            )
            return 2

        if args.build_number == "auto":
            next_build = (asc_status["latestBuildNumber"] + 1) if (asc_status and asc_status["appExists"]) else 1
        else:
            next_build = int(args.build_number)

        out_dir = args.out_dir.resolve()
        out_dir.mkdir(parents=True, exist_ok=True)
        xcarchive_path = out_dir / f"{SCHEME_NAME}.xcarchive"

        _run_generator_scripts(repo_root)

        archive_cmd = [
            "xcodebuild",
            "-project",
            str(repo_root / "ios" / f"{SCHEME_NAME}.xcodeproj"),
            "-scheme",
            SCHEME_NAME,
            "-configuration",
            "Release",
            "-destination",
            "generic/platform=iOS",
            "-archivePath",
            str(xcarchive_path),
            f"MARKETING_VERSION={marketing_version}",
            f"CURRENT_PROJECT_VERSION={next_build}",
            f"DEVELOPMENT_TEAM={creds['teamId']}",
            "-allowProvisioningUpdates",
        ]
        if p8_path is not None:
            archive_cmd.extend(
                [
                    "-authenticationKeyPath",
                    str(p8_path),
                    "-authenticationKeyID",
                    creds["keyId"],
                    "-authenticationKeyIssuerID",
                    creds["issuerId"],
                ]
            )
        archive_cmd.append("archive")

        proc = subprocess.run(archive_cmd, cwd=str(repo_root), check=False)
        if proc.returncode != 0:
            print(json.dumps({"status": "error", "stage": "archive", "exitCode": proc.returncode}, indent=2))
            return proc.returncode

        verification = _verify_xcarchive(xcarchive_path, repo_root, marketing_version)

        if args.archive_only:
            print(
                json.dumps(
                    {
                        "status": "archived",
                        "xcarchivePath": str(xcarchive_path),
                        "marketingVersion": marketing_version,
                        "buildNumber": next_build,
                        "verification": verification,
                        "asc": asc_status,
                    },
                    indent=2,
                )
            )
            return 0

        if not asc_status or not asc_status["appExists"]:
            print(
                json.dumps(
                    {
                        "status": "archived_waiting_for_asc_app",
                        "xcarchivePath": str(xcarchive_path),
                        "marketingVersion": marketing_version,
                        "buildNumber": next_build,
                        "bundleIdRegistered": bool(asc_status and asc_status["bundleIdRegistered"]),
                        "verification": verification,
                        "appStoreConnectNewApp": _new_app_instructions(),
                    },
                    indent=2,
                )
            )
            return 0

        export_dir = out_dir / "export"
        export_dir.mkdir(parents=True, exist_ok=True)
        export_options = {
            "method": "app-store-connect",
            "destination": "upload",
            "teamID": creds["teamId"],
            "signingStyle": "automatic",
            "manageAppVersionAndBuildNumber": False,
        }
        export_options_path = out_dir / "ExportOptions.plist"
        export_options_path.write_bytes(plistlib.dumps(export_options))

        export_cmd_base = [
            "xcodebuild",
            "-exportArchive",
            "-archivePath",
            str(xcarchive_path),
            "-exportOptionsPlist",
            str(export_options_path),
            "-exportPath",
            str(export_dir),
            "-allowProvisioningUpdates",
        ]
        if args.use_xcode_account:
            exp_proc = subprocess.run(export_cmd_base, cwd=str(repo_root), check=False)
            used_xcode_account = True
        else:
            export_cmd_api = [
                *export_cmd_base,
                "-authenticationKeyPath",
                str(p8_path),
                "-authenticationKeyID",
                creds["keyId"],
                "-authenticationKeyIssuerID",
                creds["issuerId"],
            ]
            exp_proc = subprocess.run(
                export_cmd_api,
                cwd=str(repo_root),
                capture_output=True,
                text=True,
                check=False,
            )
            combined = f"{exp_proc.stdout or ''}\n{exp_proc.stderr or ''}"
            if exp_proc.stdout:
                sys.stdout.write(exp_proc.stdout)
            if exp_proc.stderr:
                sys.stderr.write(exp_proc.stderr)
            used_xcode_account = False
            cloud_signing_denied = (
                "Cloud signing permission error" in combined
                or "cloud-managed distribution certificates" in combined
            )
            if exp_proc.returncode != 0 and cloud_signing_denied:
                print(
                    "ASC API key lacks cloud-managed distribution certificate access; "
                    "retrying exportArchive with Xcode's signed-in Apple Account...",
                    file=sys.stderr,
                )
                exp_proc = subprocess.run(export_cmd_base, cwd=str(repo_root), check=False)
                used_xcode_account = True
        if exp_proc.returncode != 0:
            print(json.dumps({"status": "error", "stage": "export_upload", "exitCode": exp_proc.returncode}, indent=2))
            return exp_proc.returncode

        print(
            json.dumps(
                {
                    "status": "uploaded",
                    "appId": asc_status["appId"],
                    "bundleId": BUNDLE_ID,
                    "marketingVersion": marketing_version,
                    "buildNumber": next_build,
                    "usedXcodeAccount": used_xcode_account,
                    "xcarchivePath": str(xcarchive_path),
                    "verification": verification,
                },
                indent=2,
            )
        )
        return 0
    finally:
        if p8_path is not None and p8_path.exists():
            try:
                p8_path.unlink()
            except OSError:
                pass


if __name__ == "__main__":
    raise SystemExit(main())
