from __future__ import annotations

import base64
import hashlib
import io
import json
from pathlib import Path
import secrets
import urllib.error
from zipfile import ZipFile

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
import pytest

from hosted import play_billing
from scripts import publish_play


def _make_sa() -> dict:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    ).decode("ascii")
    return {
        "client_email": "play-publisher@example.com",
        "private_key": pem,
        "token_uri": "https://oauth2.googleapis.com/token",
    }


def _make_fake_aab(tmp_path: Path, *, signed: bool = True, mapping: bool = True) -> Path:
    path = tmp_path / "app-release.aab"
    buf = io.BytesIO()
    with ZipFile(buf, "w") as zf:
        zf.writestr("base/manifest/AndroidManifest.xml", b"<manifest/>")
        zf.writestr("base/dex/classes.dex", b"dex" * 25000)
        if signed:
            zf.writestr("META-INF/UPLOAD.RSA", b"sig")
        if mapping:
            zf.writestr(
                "BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map",
                b"# compiler: R8\n",
            )
    path.write_bytes(buf.getvalue())
    return path


class _FakeResp:
    def __init__(self, body: dict | None = None):
        self._raw = json.dumps(body if body is not None else {}).encode("utf-8")

    def read(self):
        return self._raw

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False


def _http_err(url: str, code: int, message: str) -> urllib.error.HTTPError:
    payload = json.dumps({"error": {"code": code, "message": message}}).encode("utf-8")
    return urllib.error.HTTPError(url, code, message, hdrs=None, fp=io.BytesIO(payload))


def test_load_service_account_supports_familyphone_env_base64_and_placeholder():
    sa = _make_sa()
    raw_json = json.dumps(sa)
    b64_json = base64.b64encode(raw_json.encode("utf-8")).decode("ascii")

    assert play_billing.load_service_account({"FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON": "PENDING_POPULATION"}) is None
    assert play_billing.configured({"FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON": "PENDING_POPULATION"}) is False

    loaded_raw = play_billing.load_service_account({"FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON": raw_json})
    assert loaded_raw == sa
    assert play_billing.configured({"FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON": raw_json}) is True

    loaded_b64 = play_billing.load_service_account({"FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON": b64_json})
    assert loaded_b64 == sa


def test_verify_signed_aab_checks_signature_and_r8_mapping(tmp_path):
    valid = _make_fake_aab(tmp_path, signed=True, mapping=True)
    publish_play.verify_signed_aab(valid)

    (tmp_path / "u").mkdir()
    unsigned = _make_fake_aab(tmp_path / "u", signed=False, mapping=True)
    with pytest.raises(publish_play.PublishError, match="unsigned"):
        publish_play.verify_signed_aab(unsigned)

    (tmp_path / "nomap").mkdir()
    no_mapping = _make_fake_aab(tmp_path / "nomap", signed=True, mapping=False)
    with pytest.raises(publish_play.PublishError, match="deobfuscation mapping"):
        publish_play.verify_signed_aab(no_mapping)


def test_inspect_state_and_auto_version_code():
    play_billing._token_cache.clear()
    sa = _make_sa()
    seen = []

    def opener(req, timeout=30):
        seen.append((req.get_method(), req.full_url))
        if req.full_url == sa["token_uri"]:
            return _FakeResp({"access_token": "tok-" + secrets.token_urlsafe(8), "expires_in": 3600})
        if req.full_url.endswith("/edits") and req.get_method() == "POST":
            return _FakeResp({"id": "edit-42"})
        if req.full_url.endswith("/edits/edit-42/bundles"):
            return _FakeResp({"bundles": [{"versionCode": 3}, {"versionCode": 4}]})
        if req.full_url.endswith("/edits/edit-42/tracks"):
            return _FakeResp(
                {
                    "tracks": [
                        {
                            "track": "production",
                            "releases": [{"name": "1.0.0 (4)", "status": "draft", "versionCodes": ["4"]}],
                        },
                        {
                            "track": "internal",
                            "releases": [{"name": "1.0.0 (6)", "status": "completed", "versionCodes": ["6"]}],
                        },
                    ]
                }
            )
        if req.full_url.endswith("/edits/edit-42") and req.get_method() == "DELETE":
            return _FakeResp({})
        raise AssertionError(f"Unexpected request: {req.get_method()} {req.full_url}")

    pub = publish_play.PlayPublisher(sa, package="app.familyphone", now=1_798_500_000, opener=opener)
    next_vc = publish_play.resolve_next_version_code("auto", publisher=pub, min_version_code=5)
    assert next_vc == 7
    assert ("DELETE", "https://androidpublisher.googleapis.com/androidpublisher/v3/applications/app.familyphone/edits/edit-42") in seen


def test_publish_bundle_uploads_updates_track_and_commits(tmp_path):
    play_billing._token_cache.clear()
    sa = _make_sa()
    aab = _make_fake_aab(tmp_path)
    expected_sha = hashlib.sha256(aab.read_bytes()).hexdigest()
    track_put_body = {}
    committed = []

    def opener(req, timeout=30):
        if req.full_url == sa["token_uri"]:
            return _FakeResp({"access_token": "tok-" + secrets.token_urlsafe(8), "expires_in": 3600})
        if req.full_url.endswith("/edits") and req.get_method() == "POST":
            return _FakeResp({"id": "edit-99"})
        if "/upload/androidpublisher/v3/" in req.full_url and req.full_url.endswith("/bundles?uploadType=media"):
            assert req.get_header("Content-type") == "application/octet-stream"
            assert hashlib.sha256(req.data).hexdigest() == expected_sha
            return _FakeResp({"versionCode": 7, "sha256": expected_sha})
        if req.full_url.endswith("/edits/edit-99/tracks/production") and req.get_method() == "PUT":
            track_put_body.update(json.loads(req.data.decode("utf-8")))
            return _FakeResp(track_put_body)
        if req.full_url.endswith("/edits/edit-99:commit") and req.get_method() == "POST":
            committed.append(req.full_url)
            return _FakeResp({"id": "edit-99"})
        raise AssertionError(f"Unexpected request: {req.get_method()} {req.full_url}")

    pub = publish_play.PlayPublisher(sa, package="app.familyphone", now=1_798_500_000, opener=opener)
    res = pub.publish_bundle(
        aab,
        track="production",
        status="auto",
        release_name="1.0.0 (7)",
        release_notes="Global app icons and immediate active-policy sync.",
    )
    assert res["versionCode"] == 7
    assert res["status"] == "completed"
    assert res["fellBackToDraft"] is False
    assert res["sha256"] == expected_sha
    assert len(committed) == 1
    assert track_put_body == {
        "track": "production",
        "releases": [
            {
                "name": "1.0.0 (7)",
                "versionCodes": ["7"],
                "status": "completed",
                "releaseNotes": [
                    {"language": "en-US", "text": "Global app icons and immediate active-policy sync."}
                ],
            }
        ],
    }


def test_publish_bundle_auto_falls_back_to_draft_and_changes_not_sent(tmp_path):
    play_billing._token_cache.clear()
    sa = _make_sa()
    aab = _make_fake_aab(tmp_path)
    expected_sha = hashlib.sha256(aab.read_bytes()).hexdigest()
    put_statuses = []
    commit_urls = []

    def opener(req, timeout=30):
        if req.full_url == sa["token_uri"]:
            return _FakeResp({"access_token": "tok-" + secrets.token_urlsafe(8), "expires_in": 3600})
        if req.full_url.endswith("/edits") and req.get_method() == "POST":
            return _FakeResp({"id": "edit-draft"})
        if req.full_url.endswith("/bundles?uploadType=media"):
            return _FakeResp({"versionCode": 5, "sha256": expected_sha})
        if "/tracks/production" in req.full_url and req.get_method() == "PUT":
            payload = json.loads(req.data.decode("utf-8"))
            st = payload["releases"][0]["status"]
            put_statuses.append(st)
            if st == "completed":
                raise _http_err(req.full_url, 400, "Only releases with status draft may be created on draft app.")
            return _FakeResp(payload)
        if ":commit" in req.full_url and req.get_method() == "POST":
            commit_urls.append(req.full_url)
            if "changesNotSentForReview=true" not in req.full_url:
                raise _http_err(
                    req.full_url,
                    400,
                    "Changes cannot be sent for review automatically. Please set the query parameter changesNotSentForReview to true.",
                )
            return _FakeResp({"id": "edit-draft"})
        raise AssertionError(f"Unexpected request: {req.get_method()} {req.full_url}")

    pub = publish_play.PlayPublisher(sa, package="app.familyphone", now=1_798_500_000, opener=opener)
    res = pub.publish_bundle(aab, track="production", status="auto", release_name="1.0.0 (5)")
    assert put_statuses == ["completed", "draft"]
    assert res["status"] == "draft"
    assert res["fellBackToDraft"] is True
    assert res["changesNotSentForReview"] is True
    assert commit_urls[-1].endswith("/edits/edit-draft:commit?changesNotSentForReview=true")


def test_first_upload_404_gives_actionable_guidance():
    play_billing._token_cache.clear()
    sa = _make_sa()

    def opener(req, timeout=30):
        if req.full_url == sa["token_uri"]:
            return _FakeResp({"access_token": "tok-" + secrets.token_urlsafe(8), "expires_in": 3600})
        raise _http_err(req.full_url, 404, "Package not found: app.familyphone.")

    pub = publish_play.PlayPublisher(sa, package="app.familyphone", now=1_798_500_000, opener=opener)
    with pytest.raises(publish_play.PublishError, match="very first .aab"):
        pub.inspect_state()
