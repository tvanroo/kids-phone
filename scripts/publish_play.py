"""Build signed Family Phone artifacts and publish updates to Google Play."""
from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory
import urllib.error
import urllib.parse
import urllib.request
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
if str(ROOT) not in sys.path:
    sys.path.insert(0, str(ROOT))

from hosted import play_billing  # noqa: E402

API_BASE = "https://androidpublisher.googleapis.com/androidpublisher/v3/applications"
UPLOAD_BASE = "https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications"
VALID_STATUSES = ("auto", "completed", "inProgress", "draft", "halted")
MAX_NOTES_LEN = 500


class PublishError(RuntimeError):
    """Actionable failure during build, Play API upload, or APK deployment."""


def _read_http_error_detail(exc: urllib.error.HTTPError) -> str:
    try:
        raw = exc.read().decode("utf-8", errors="replace").strip()
    except OSError:
        return ""
    if not raw:
        return ""
    try:
        parsed = json.loads(raw)
        err = parsed.get("error")
        if isinstance(err, dict) and isinstance(err.get("message"), str):
            return err["message"].strip()
    except ValueError:
        pass
    return raw[:400]


class PlayPublisher:
    """Thin client for Google Play Android Publisher v3 Edits API."""

    def __init__(self, sa: dict, *, package: str | None = None, now=None, opener=None):
        if not sa or not sa.get("client_email") or not sa.get("private_key"):
            raise PublishError(
                "Google Play service account is not configured. Populate "
                "FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON in Bitwarden Secrets Manager (MacRelay) "
                "or set PLAY_SERVICE_ACCOUNT_FILE."
            )
        self.sa = sa
        self.package = (package or play_billing.package_name()).strip()
        self.now = now
        self.opener = opener or urllib.request.urlopen

    def _token(self) -> str:
        return play_billing.get_access_token(self.sa, now=self.now, opener=self.opener)

    def _request(
        self,
        method: str,
        url: str,
        *,
        body: bytes | None = None,
        content_type: str = "application/json",
        timeout: int = 30,
    ) -> dict:
        headers = {
            "Authorization": f"Bearer {self._token()}",
            "Accept": "application/json",
        }
        if body is not None:
            headers["Content-Type"] = content_type
            headers["Content-Length"] = str(len(body))
        req = urllib.request.Request(url, data=body, method=method, headers=headers)
        try:
            with self.opener(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8").strip()
                return json.loads(raw) if raw else {}
        except urllib.error.HTTPError as exc:
            detail = _read_http_error_detail(exc)
            if exc.code == 404 and "/edits" in url:
                raise PublishError(
                    f"Google Play returned 404 for {self.package} ({detail or 'not found'}). "
                    "Google requires the very first .aab to be uploaded once manually in "
                    "Play Console before automated API updates are enabled."
                ) from exc
            if exc.code in (401, 403):
                raise PublishError(
                    f"Google Play denied access ({exc.code}: {detail or 'forbidden'}). "
                    "Verify the service account is invited under Play Console -> Users and "
                    f"permissions with Release permissions for {self.package}."
                ) from exc
            raise PublishError(
                f"Google Play API {method} failed ({exc.code}): {detail or exc.reason}"
            ) from exc

    def _pkg_url(self, suffix: str, *, upload: bool = False) -> str:
        base = UPLOAD_BASE if upload else API_BASE
        quoted_pkg = urllib.parse.quote(self.package, safe="")
        return f"{base}/{quoted_pkg}{suffix}"

    def create_edit(self) -> str:
        resp = self._request("POST", self._pkg_url("/edits"), body=b"{}")
        edit_id = str(resp.get("id") or "").strip()
        if not edit_id:
            raise PublishError("Google Play edits.insert did not return an edit id")
        return edit_id

    def delete_edit(self, edit_id: str) -> None:
        quoted_id = urllib.parse.quote(edit_id, safe="")
        self._request("DELETE", self._pkg_url(f"/edits/{quoted_id}"))

    def list_bundles(self, edit_id: str) -> list[dict]:
        quoted_id = urllib.parse.quote(edit_id, safe="")
        resp = self._request("GET", self._pkg_url(f"/edits/{quoted_id}/bundles"))
        bundles = resp.get("bundles")
        return [b for b in bundles if isinstance(b, dict)] if isinstance(bundles, list) else []

    def list_tracks(self, edit_id: str) -> list[dict]:
        quoted_id = urllib.parse.quote(edit_id, safe="")
        resp = self._request("GET", self._pkg_url(f"/edits/{quoted_id}/tracks"))
        tracks = resp.get("tracks")
        return [t for t in tracks if isinstance(t, dict)] if isinstance(tracks, list) else []

    def inspect_state(self) -> dict:
        edit_id = self.create_edit()
        try:
            bundles = self.list_bundles(edit_id)
            tracks = self.list_tracks(edit_id)
        finally:
            try:
                self.delete_edit(edit_id)
            except PublishError:
                pass
        codes: set[int] = set()
        for bundle in bundles:
            vc = bundle.get("versionCode")
            if isinstance(vc, int) or (isinstance(vc, str) and vc.isdigit()):
                codes.add(int(vc))
        track_summary: dict[str, list[dict]] = {}
        for track in tracks:
            tname = str(track.get("track") or "")
            releases_out = []
            for rel in track.get("releases") or []:
                if not isinstance(rel, dict):
                    continue
                rel_codes = []
                for vc in rel.get("versionCodes") or []:
                    if isinstance(vc, int) or (isinstance(vc, str) and vc.isdigit()):
                        ivc = int(vc)
                        codes.add(ivc)
                        rel_codes.append(ivc)
                releases_out.append(
                    {
                        "name": str(rel.get("name") or ""),
                        "status": str(rel.get("status") or ""),
                        "versionCodes": rel_codes,
                    }
                )
            if tname:
                track_summary[tname] = releases_out
        return {
            "package": self.package,
            "highestVersionCode": max(codes, default=0),
            "bundleCount": len(bundles),
            "tracks": track_summary,
        }

    def upload_bundle(self, edit_id: str, aab_path: Path) -> dict:
        aab_bytes = aab_path.read_bytes()
        expected_sha256 = hashlib.sha256(aab_bytes).hexdigest()
        quoted_id = urllib.parse.quote(edit_id, safe="")
        url = self._pkg_url(f"/edits/{quoted_id}/bundles?uploadType=media", upload=True)
        resp = self._request(
            "POST",
            url,
            body=aab_bytes,
            content_type="application/octet-stream",
            timeout=300,
        )
        remote_sha = str(resp.get("sha256") or "").strip().lower()
        if remote_sha and remote_sha != expected_sha256:
            raise PublishError(
                f"Uploaded AAB SHA-256 mismatch (expected {expected_sha256}, got {remote_sha})"
            )
        vc = resp.get("versionCode")
        if not (isinstance(vc, int) or (isinstance(vc, str) and vc.isdigit())):
            raise PublishError("Google Play bundle upload response missing versionCode")
        return {"versionCode": int(vc), "sha256": expected_sha256}

    def update_track(
        self,
        edit_id: str,
        track: str,
        version_code: int,
        *,
        status: str = "completed",
        release_name: str = "",
        release_notes: str = "",
        language: str = "en-US",
        user_fraction: float | None = None,
    ) -> dict:
        notes_clean = release_notes.strip()
        if len(notes_clean) > MAX_NOTES_LEN:
            raise PublishError(
                f"Release notes exceed Google Play {MAX_NOTES_LEN}-character limit "
                f"({len(notes_clean)} chars)"
            )
        release: dict = {
            "versionCodes": [str(version_code)],
            "status": status,
        }
        if release_name.strip():
            release["name"] = release_name.strip()
        if notes_clean:
            release["releaseNotes"] = [{"language": language, "text": notes_clean}]
        if status == "inProgress":
            if user_fraction is None or not (0.0 < user_fraction < 1.0):
                raise PublishError("Staged rollout requires --rollout between 0.01 and 0.99")
            release["userFraction"] = round(float(user_fraction), 4)
        payload = json.dumps({"track": track, "releases": [release]}).encode("utf-8")
        quoted_id = urllib.parse.quote(edit_id, safe="")
        quoted_track = urllib.parse.quote(track, safe="")
        return self._request("PUT", self._pkg_url(f"/edits/{quoted_id}/tracks/{quoted_track}"), body=payload)

    def commit_edit(self, edit_id: str, *, changes_not_sent_for_review: bool = False) -> dict:
        quoted_id = urllib.parse.quote(edit_id, safe="")
        query = "?changesNotSentForReview=true" if changes_not_sent_for_review else ""
        return self._request("POST", self._pkg_url(f"/edits/{quoted_id}:commit{query}"), body=b"")

    def publish_bundle(
        self,
        aab_path: Path,
        *,
        track: str = "production",
        status: str = "auto",
        release_name: str = "",
        release_notes: str = "",
        language: str = "en-US",
        user_fraction: float | None = None,
        changes_not_sent_for_review: bool = False,
    ) -> dict:
        if status not in VALID_STATUSES:
            raise PublishError(f"Unsupported release status: {status}")
        auto_mode = status == "auto"
        desired_status = (
            ("inProgress" if user_fraction is not None else "completed")
            if auto_mode
            else status
        )

        edit_id = self.create_edit()
        uploaded = self.upload_bundle(edit_id, aab_path)
        vc = uploaded["versionCode"]
        resolved_name = release_name.strip() or str(vc)
        final_status = desired_status
        fell_back_to_draft = False
        auto_not_sent = changes_not_sent_for_review

        try:
            self.update_track(
                edit_id,
                track,
                vc,
                status=final_status,
                release_name=resolved_name,
                release_notes=release_notes,
                language=language,
                user_fraction=user_fraction if final_status == "inProgress" else None,
            )
        except PublishError as exc:
            if auto_mode and "draft app" in str(exc).lower() and final_status != "draft":
                final_status = "draft"
                fell_back_to_draft = True
                self.update_track(
                    edit_id,
                    track,
                    vc,
                    status="draft",
                    release_name=resolved_name,
                    release_notes=release_notes,
                    language=language,
                )
            else:
                raise

        try:
            self.commit_edit(edit_id, changes_not_sent_for_review=auto_not_sent)
        except PublishError as exc:
            msg_lower = str(exc).lower()
            if auto_mode and "draft app" in msg_lower and final_status != "draft":
                final_status = "draft"
                fell_back_to_draft = True
                self.update_track(
                    edit_id,
                    track,
                    vc,
                    status="draft",
                    release_name=resolved_name,
                    release_notes=release_notes,
                    language=language,
                )
                self.commit_edit(edit_id, changes_not_sent_for_review=auto_not_sent)
            elif auto_mode and not auto_not_sent and "changesnotsentforreview" in msg_lower.replace("_", ""):
                auto_not_sent = True
                self.commit_edit(edit_id, changes_not_sent_for_review=True)
            else:
                raise

        return {
            "package": self.package,
            "editId": edit_id,
            "track": track,
            "status": final_status,
            "fellBackToDraft": fell_back_to_draft,
            "changesNotSentForReview": auto_not_sent,
            "versionCode": vc,
            "releaseName": resolved_name,
            "sha256": uploaded["sha256"],
        }


def resolve_gradle_binary(explicit: str | None = None, env: dict | None = None) -> Path:
    source = os.environ if env is None else env
    for candidate in (explicit, source.get("GRADLE_BIN")):
        if candidate:
            path = Path(candidate).expanduser()
            if path.is_file() and os.access(path, os.X_OK):
                return path
            raise PublishError(f"Gradle binary is not executable: {path}")
    gradlew = ROOT / "android" / "gradlew"
    if gradlew.is_file() and os.access(gradlew, os.X_OK):
        return gradlew
    which_gradle = shutil.which("gradle")
    if which_gradle:
        return Path(which_gradle)
    dists_root = Path.home() / ".gradle" / "wrapper" / "dists"
    if dists_root.is_dir():
        candidates = sorted(dists_root.glob("gradle-*-bin/*/gradle-*/bin/gradle"), reverse=True)
        for cand in candidates:
            if cand.is_file() and os.access(cand, os.X_OK):
                return cand
    raise PublishError("Could not locate Gradle binary; set GRADLE_BIN or pass --gradle")


def verify_signed_aab(aab_path: Path) -> None:
    if not aab_path.is_file() or aab_path.stat().st_size < 64_000:
        raise PublishError(f"Release AAB missing or unexpectedly small: {aab_path}")
    with ZipFile(aab_path, "r") as zf:
        names = zf.namelist()
    if "base/manifest/AndroidManifest.xml" not in names:
        raise PublishError("AAB is missing base/manifest/AndroidManifest.xml")
    has_sig = any(
        n.startswith("META-INF/") and n.upper().endswith((".RSA", ".EC", ".DSA"))
        for n in names
    )
    if not has_sig:
        raise PublishError(
            "Release AAB is unsigned (missing META-INF/*.RSA|EC|DSA). "
            "Check upload keystore credentials in Bitwarden Secrets Manager."
        )
    if "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map" not in names:
        raise PublishError(
            "Release AAB is missing R8/ProGuard deobfuscation mapping "
            "(BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map)"
        )


def build_release_artifacts(
    *,
    version_code: int,
    version_name: str,
    out_dir: Path,
    build_apk: bool = True,
    gradle_bin: str | None = None,
    env: dict | None = None,
) -> dict[str, Path]:
    if not (1 <= version_code <= 2_100_000_000):
        raise PublishError(f"Invalid versionCode: {version_code}")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+(?:-[A-Za-z0-9._-]+)?", version_name):
        raise PublishError(f"Invalid versionName: {version_name}")

    source_env = dict(os.environ if env is None else env)
    gradle = resolve_gradle_binary(gradle_bin, source_env)

    if not source_env.get("JAVA_HOME"):
        brew_jdk = Path("/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home")
        if brew_jdk.is_dir():
            source_env["JAVA_HOME"] = str(brew_jdk)
    if not source_env.get("ANDROID_HOME"):
        mac_sdk = Path.home() / "Library" / "Android" / "sdk"
        if mac_sdk.is_dir():
            source_env["ANDROID_HOME"] = str(mac_sdk)

    keystore_path_raw = (source_env.get("FAMILYPHONE_UPLOAD_KEYSTORE_PATH") or "").strip()
    keystore_b64 = (
        source_env.get("FAMILYPHONE_ANDROID_UPLOAD_KEYSTORE_B64")
        or source_env.get("FAMILYPHONE_UPLOAD_KEYSTORE_B64")
        or ""
    ).strip()
    if not keystore_path_raw and not keystore_b64:
        raise PublishError(
            "Missing upload keystore: set FAMILYPHONE_ANDROID_UPLOAD_KEYSTORE_B64 (via codex-bws) "
            "or FAMILYPHONE_UPLOAD_KEYSTORE_PATH"
        )

    for primary, alt in (
        ("FAMILYPHONE_UPLOAD_KEYSTORE_PASSWORD", "FAMILYPHONE_ANDROID_UPLOAD_KEYSTORE_PASSWORD"),
        ("FAMILYPHONE_UPLOAD_KEY_ALIAS", "FAMILYPHONE_ANDROID_UPLOAD_KEY_ALIAS"),
        ("FAMILYPHONE_UPLOAD_KEY_PASSWORD", "FAMILYPHONE_ANDROID_UPLOAD_KEY_PASSWORD"),
    ):
        val = (source_env.get(primary) or source_env.get(alt) or "").strip()
        if not val:
            raise PublishError(f"Missing signing environment variable {alt}")
        source_env[primary] = val

    out_dir.mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory() as tmp:
        if not keystore_path_raw:
            ks_file = Path(tmp) / "upload-keystore.bin"
            ks_file.write_bytes(base64.b64decode(keystore_b64))
            os.chmod(ks_file, 0o600)
            source_env["FAMILYPHONE_UPLOAD_KEYSTORE_PATH"] = str(ks_file)

        tasks = [":app:bundleRelease"]
        if build_apk:
            tasks.append(":app:assembleRelease")

        cmd = [
            str(gradle),
            "--no-daemon",
            f"-PkidsPhoneVersionCode={version_code}",
            f"-PkidsPhoneVersionName={version_name}",
            *tasks,
        ]
        proc = subprocess.run(cmd, cwd=ROOT / "android", env=source_env)
        if proc.returncode != 0:
            raise PublishError(f"Gradle release build failed with exit code {proc.returncode}")

        built_aab = ROOT / "android/app/build/outputs/bundle/release/app-release.aab"
        verify_signed_aab(built_aab)
        dest_aab = out_dir / f"app-familyphone-{version_name}-vc{version_code}-release.aab"
        shutil.copy2(built_aab, dest_aab)
        outputs = {"aab": dest_aab}

        if build_apk:
            built_apk = ROOT / "android/app/build/outputs/apk/release/app-release.apk"
            if not built_apk.is_file():
                raise PublishError(f"Expected signed release APK at {built_apk}")
            dest_apk = out_dir / f"app-familyphone-{version_name}-vc{version_code}-release.apk"
            shutil.copy2(built_apk, dest_apk)
            outputs["apk"] = dest_apk

    return outputs


def sync_hosted_apk(
    apk_path: Path,
    *,
    remote_apk_path: str = "/var/lib/kids-phone/familyphone.apk",
    env: dict | None = None,
) -> str:
    """Upload the signed release APK to the hosted server for 6-tap QR provisioning."""
    source_env = os.environ if env is None else env
    target = (source_env.get("FAMILYPHONE_DEPLOY_SSH_TARGET") or "").strip()
    proxy = (source_env.get("FAMILYPHONE_DEPLOY_SSH_PROXY") or "").strip()
    ct_id = (source_env.get("FAMILYPHONE_DEPLOY_CT_ID") or "").strip()
    ssh_key = (
        source_env.get("FAMILYPHONE_DEPLOY_SSH_KEY")
        or source_env.get("CARDBOX_PVE01_DEPLOY_SSH_KEY")
        or ""
    ).strip()
    if not target or not ssh_key:
        raise PublishError(
            "Hosted APK sync requires FAMILYPHONE_DEPLOY_SSH_TARGET and "
            "FAMILYPHONE_DEPLOY_SSH_KEY (or CARDBOX_PVE01_DEPLOY_SSH_KEY)"
        )
    if ct_id and not ct_id.isdigit():
        raise PublishError("FAMILYPHONE_DEPLOY_CT_ID must be numeric")

    apk_bytes = apk_path.read_bytes()
    expected_sha = hashlib.sha256(apk_bytes).hexdigest()

    with TemporaryDirectory() as tmp:
        key_file = Path(tmp) / "deploy_ssh_key"
        key_file.write_text(ssh_key + "\n", encoding="utf-8")
        os.chmod(key_file, 0o600)

        ssh_cmd = ["ssh", "-i", str(key_file), "-o", "StrictHostKeyChecking=accept-new"]
        if proxy:
            proxy_cmd = (
                f"ssh -i {key_file} -o StrictHostKeyChecking=accept-new -W %h:%p {proxy}"
            )
            ssh_cmd.extend(["-o", f"ProxyCommand={proxy_cmd}"])
        ssh_cmd.append(target)

        quoted_dest = urllib.parse.quote(remote_apk_path, safe="/._-")
        if quoted_dest != remote_apk_path:
            raise PublishError(f"Unsafe remote APK path: {remote_apk_path}")

        write_snippet = (
            f"tmp={remote_apk_path}.tmp.$$ && cat > \"$tmp\" && "
            f"chmod 0644 \"$tmp\" && mv \"$tmp\" {remote_apk_path} && "
            f"sha256sum {remote_apk_path}"
        )
        if ct_id:
            remote_cmd = f"pct exec {ct_id} -- sh -c '{write_snippet}'"
        else:
            remote_cmd = f"sh -c '{write_snippet}'"

        proc = subprocess.run(
            [*ssh_cmd, remote_cmd],
            input=apk_bytes,
            capture_output=True,
            timeout=120,
        )
        if proc.returncode != 0:
            err = proc.stderr.decode("utf-8", errors="replace").strip()
            raise PublishError(f"Hosted APK upload failed: {err or proc.returncode}")
        remote_out = proc.stdout.decode("utf-8", errors="replace").strip()
        remote_sha = remote_out.split()[0] if remote_out else ""
        if remote_sha != expected_sha:
            raise PublishError(
                f"Hosted APK SHA-256 mismatch (expected {expected_sha}, got {remote_sha})"
            )
    return expected_sha


def sync_hosted_play_service_account(
    *,
    remote_sa_path: str = "/etc/kids-phone/play-service-account.json",
    remote_env_path: str = "/etc/kids-phone/play.env",
    env: dict | None = None,
) -> str:
    """Provision the verified Play service account onto the hosted runtime for Play Billing."""
    source_env = os.environ if env is None else env
    sa = play_billing.load_service_account(source_env)
    if not sa or not play_billing.configured(source_env):
        raise PublishError("Play service account is not configured in the current environment")
    target = (source_env.get("FAMILYPHONE_DEPLOY_SSH_TARGET") or "").strip()
    proxy = (source_env.get("FAMILYPHONE_DEPLOY_SSH_PROXY") or "").strip()
    ct_id = (source_env.get("FAMILYPHONE_DEPLOY_CT_ID") or "").strip()
    ssh_key = (
        source_env.get("FAMILYPHONE_DEPLOY_SSH_KEY")
        or source_env.get("CARDBOX_PVE01_DEPLOY_SSH_KEY")
        or ""
    ).strip()
    if not target or not ssh_key:
        raise PublishError(
            "Hosted service account sync requires FAMILYPHONE_DEPLOY_SSH_TARGET and SSH key"
        )
    if ct_id and not ct_id.isdigit():
        raise PublishError("FAMILYPHONE_DEPLOY_CT_ID must be numeric")

    canonical_bytes = (json.dumps(sa, indent=2, sort_keys=True) + "\n").encode("utf-8")
    payload_b64 = base64.b64encode(canonical_bytes).decode("ascii")
    remote_py = f"""
import base64, os, subprocess
sa_path = {remote_sa_path!r}
env_path = {remote_env_path!r}
os.makedirs(os.path.dirname(sa_path), exist_ok=True)
data = base64.b64decode({payload_b64!r})
tmp = sa_path + ".tmp"
with open(tmp, "wb") as fh:
    fh.write(data)
os.chmod(tmp, 0o640)
try:
    import grp
    gid = grp.getgrnam("kids-phone").gr_gid
    os.chown(tmp, 0, gid)
except KeyError:
    pass
os.replace(tmp, sa_path)
lines = []
if os.path.exists(env_path):
    lines = [
        ln for ln in open(env_path, "r", encoding="utf-8").read().splitlines()
        if not ln.startswith("PLAY_SERVICE_ACCOUNT_FILE=")
    ]
lines.append("PLAY_SERVICE_ACCOUNT_FILE=" + sa_path)
with open(env_path, "w", encoding="utf-8") as fh:
    fh.write("\\n".join(lines) + "\\n")
subprocess.run(["systemctl", "restart", "kids-phone.service"], check=True)
subprocess.run(["systemctl", "is-active", "--quiet", "kids-phone.service"], check=True)
print("ACTIVE")
"""
    with TemporaryDirectory() as tmp:
        key_file = Path(tmp) / "deploy_ssh_key"
        key_file.write_text(ssh_key + "\n", encoding="utf-8")
        os.chmod(key_file, 0o600)

        ssh_cmd = ["ssh", "-i", str(key_file), "-o", "StrictHostKeyChecking=accept-new"]
        if proxy:
            proxy_cmd = (
                f"ssh -i {key_file} -o StrictHostKeyChecking=accept-new -W %h:%p {proxy}"
            )
            ssh_cmd.extend(["-o", f"ProxyCommand={proxy_cmd}"])
        ssh_cmd.append(target)
        remote_cmd = f"pct exec {ct_id} -- python3 -" if ct_id else "python3 -"
        proc = subprocess.run(
            [*ssh_cmd, remote_cmd],
            input=remote_py.encode("utf-8"),
            capture_output=True,
            timeout=60,
        )
        if proc.returncode != 0 or b"ACTIVE" not in proc.stdout:
            err = proc.stderr.decode("utf-8", errors="replace").strip()
            raise PublishError(f"Failed to configure hosted Play service account: {err}")
    return str(sa.get("client_email") or "")


def resolve_next_version_code(
    requested: str,
    *,
    publisher: PlayPublisher | None,
    min_version_code: int = 1,
) -> int:
    value = requested.strip().lower()
    if value != "auto":
        if not value.isdigit() or int(value) < 1:
            raise PublishError(f"--version-code must be 'auto' or a positive integer (got {requested!r})")
        return int(value)
    if publisher is None:
        raise PublishError("--version-code auto requires a configured Google Play service account")
    state = publisher.inspect_state()
    return max(int(state["highestVersionCode"]) + 1, min_version_code)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--package", default=None, help="Android applicationId (default: app.familyphone)")
    parser.add_argument(
        "--track",
        default="production",
        help="Google Play track: internal, alpha, beta, production, or custom closed track",
    )
    parser.add_argument(
        "--status",
        choices=VALID_STATUSES,
        default="auto",
        help="Play release status (default: auto -> completed/inProgress, or draft if draft app)",
    )
    parser.add_argument(
        "--version-code",
        default="auto",
        help="Android versionCode integer, or 'auto' to increment highest versionCode on Google Play",
    )
    parser.add_argument("--min-version-code", type=int, default=5, help="Floor when --version-code=auto")
    parser.add_argument("--version-name", default="1.0.0", help="Marketing versionName (e.g. 1.0.0)")
    parser.add_argument("--release-name", default="", help="Optional Play Console release label")
    parser.add_argument(
        "--notes",
        default="Bug fixes, policy sync updates, and reliability improvements.",
        help="What's new release notes (max 500 characters)",
    )
    parser.add_argument("--notes-file", type=Path, default=None, help="Read release notes from UTF-8 file")
    parser.add_argument("--language", default="en-US", help="BCP-47 language tag for release notes")
    parser.add_argument(
        "--rollout",
        type=float,
        default=None,
        help="Staged rollout user fraction between 0.01 and 0.99",
    )
    parser.add_argument(
        "--changes-not-sent-for-review",
        action="store_true",
        help="Pass changesNotSentForReview=true on edits.commit",
    )
    parser.add_argument("--aab", type=Path, default=None, help="Publish an existing signed .aab instead of building")
    parser.add_argument("--apk", type=Path, default=None, help="Existing signed .apk for --sync-hosted-apk")
    parser.add_argument(
        "--out-dir",
        type=Path,
        default=ROOT / ".lab" / "play-releases",
        help="Directory for built signed release artifacts",
    )
    parser.add_argument("--skip-apk", action="store_true", help="Build only the .aab bundle")
    parser.add_argument("--gradle", default=None, help="Explicit path to Gradle binary")
    parser.add_argument(
        "--check",
        action="store_true",
        help="Verify Google Play service account access and print current track version codes",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Build and verify signed release artifacts without uploading to Google Play",
    )
    parser.add_argument(
        "--sync-hosted-apk",
        action="store_true",
        help="Also deploy the signed release APK to the hosted QR-provisioning download endpoint",
    )
    parser.add_argument(
        "--sync-hosted-billing-sa",
        action="store_true",
        help="Provision the verified Play service account onto the hosted server for Play Billing",
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    notes = args.notes_file.read_text(encoding="utf-8") if args.notes_file else args.notes

    sa = play_billing.load_service_account()
    publisher = PlayPublisher(sa, package=args.package) if sa else None

    if args.check:
        if publisher is None:
            raise PublishError(
                "Google Play service account is not populated yet. Add the JSON key to "
                "Bitwarden Secrets Manager (MacRelay -> FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON)."
            )
        state = publisher.inspect_state()
        print(json.dumps(state, indent=2, sort_keys=True))
        return 0

    if args.sync_hosted_billing_sa:
        if publisher is None:
            raise PublishError("Cannot sync unconfigured Play service account")
        email = sync_hosted_play_service_account()
        print(json.dumps({"hostedBillingServiceAccount": email, "status": "active"}, indent=2))
        return 0

    aab_path = args.aab
    apk_path = args.apk
    if aab_path is not None:
        verify_signed_aab(aab_path)
    else:
        version_code = resolve_next_version_code(
            args.version_code,
            publisher=publisher,
            min_version_code=args.min_version_code,
        )
        built = build_release_artifacts(
            version_code=version_code,
            version_name=args.version_name,
            out_dir=args.out_dir,
            build_apk=not args.skip_apk or args.sync_hosted_apk,
            gradle_bin=args.gradle,
        )
        aab_path = built["aab"]
        apk_path = built.get("apk")
        release_label = args.release_name.strip() or f"{args.version_name} ({version_code})"
    if args.aab is not None:
        release_label = args.release_name.strip()

    summary: dict = {
        "aab": str(aab_path),
        "aabSha256": hashlib.sha256(aab_path.read_bytes()).hexdigest(),
    }
    if apk_path is not None:
        summary["apk"] = str(apk_path)
        summary["apkSha256"] = hashlib.sha256(apk_path.read_bytes()).hexdigest()

    if args.dry_run:
        summary["dryRun"] = True
        print(json.dumps(summary, indent=2, sort_keys=True))
        return 0

    if publisher is None:
        raise PublishError(
            "Google Play service account is not configured; cannot upload AAB. "
            "Populate FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON in Bitwarden Secrets Manager "
            "or pass --dry-run to only build signed artifacts."
        )

    play_result = publisher.publish_bundle(
        aab_path,
        track=args.track,
        status=args.status,
        release_name=release_label,
        release_notes=notes,
        language=args.language,
        user_fraction=args.rollout,
        changes_not_sent_for_review=args.changes_not_sent_for_review,
    )
    summary["googlePlay"] = play_result

    if args.sync_hosted_apk or os.environ.get("FAMILYPHONE_SYNC_HOSTED_APK") == "1":
        if apk_path is None:
            raise PublishError("--sync-hosted-apk requires a built or provided --apk")
        summary["hostedApkSha256"] = sync_hosted_apk(apk_path)

    print(json.dumps(summary, indent=2, sort_keys=True))
    return 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except PublishError as exc:
        print(f"error: {exc}", file=sys.stderr)
        raise SystemExit(1)
