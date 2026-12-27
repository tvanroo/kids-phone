"""Minimal Cloudflare Email Sender (CFES) HTTP client matching mac-relay-platform."""
import base64
import hashlib
import hmac
import json
import os
import secrets
import time
import urllib.error
import urllib.request

DEFAULT_CFES_ENDPOINT = "https://cloudflare-email-sender.toby-vanroojen.workers.dev/v1/send"


class CfesDeliveryError(RuntimeError):
    """Raised when CFES rejects or fails to accept an email delivery request."""

    def __init__(self, message: str, status_code: int | None = None):
        super().__init__(message)
        self.status_code = status_code


def configured(env=None) -> bool:
    source = os.environ if env is None else env
    return (
        len(source.get("CFES_HMAC_SECRET", "").encode("utf-8")) >= 16
        and bool(source.get("CFES_FROM_ADDRESS", "").strip())
    )


def send_email(
    to: str,
    subject: str,
    text: str,
    *,
    endpoint: str | None = None,
    client_id: str | None = None,
    from_address: str | None = None,
    hmac_secret: str | bytes | None = None,
    now=None,
    nonce: str | None = None,
    opener=None,
) -> None:
    target_endpoint = endpoint or os.environ.get("CFES_ENDPOINT") or DEFAULT_CFES_ENDPOINT
    target_client = client_id or os.environ.get("CFES_CLIENT_ID") or "mac-relay-prod"
    target_from = (from_address or os.environ.get("CFES_FROM_ADDRESS") or "").strip()
    if not target_from or "@" not in target_from:
        raise CfesDeliveryError("CFES_FROM_ADDRESS is required")
    raw_secret = os.environ.get("CFES_HMAC_SECRET", "") if hmac_secret is None else hmac_secret
    secret_bytes = raw_secret.encode("utf-8") if isinstance(raw_secret, str) else bytes(raw_secret)
    if len(secret_bytes) < 16:
        raise CfesDeliveryError("CFES HMAC secret must be at least 16 bytes")

    payload = {
        "from": target_from,
        "to": to,
        "subject": subject,
        "text": text,
    }
    raw_bytes = json.dumps(payload, separators=(",", ":")).encode("utf-8")
    ts = str(int(now() if callable(now) else (now if now is not None else time.time())))
    req_nonce = nonce or base64.urlsafe_b64encode(secrets.token_bytes(16)).decode("ascii").rstrip("=")
    mac_input = f"{ts}.{req_nonce}.".encode("utf-8") + raw_bytes
    sig_hex = hmac.new(secret_bytes, mac_input, hashlib.sha256).hexdigest()

    req = urllib.request.Request(
        target_endpoint,
        data=raw_bytes,
        method="POST",
        headers={
            "Content-Type": "application/json; charset=utf-8",
            "X-CFES-Client": target_client,
            "X-CFES-Timestamp": ts,
            "X-CFES-Nonce": req_nonce,
            "X-CFES-Signature": f"sha256={sig_hex}",
        },
    )
    open_fn = opener or urllib.request.urlopen
    try:
        with open_fn(req, timeout=10) as resp:
            status = getattr(resp, "status", 200)
            body = resp.read()
    except urllib.error.HTTPError as exc:
        raise CfesDeliveryError(f"CFES HTTP error {exc.code}", exc.code) from None
    except OSError:
        raise CfesDeliveryError("CFES network request failed") from None

    if not (200 <= status < 300):
        raise CfesDeliveryError(f"CFES HTTP error {status}", status)

    try:
        parsed = json.loads(body.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        raise CfesDeliveryError("CFES invalid JSON response", status) from None

    if not isinstance(parsed, dict) or parsed.get("ok") is not True:
        raise CfesDeliveryError("CFES response ok !== true", status)

    if "accepted" in parsed:
        acc = parsed["accepted"]
        count = len(acc) if isinstance(acc, list) else acc if type(acc) is int else -1
        if count != 1:
            raise CfesDeliveryError("CFES accepted recipient count must equal 1", status)
