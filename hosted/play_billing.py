"""Google Play Android Publisher API (subscriptions v2) and RTDN push parser."""
from __future__ import annotations

import base64
from datetime import datetime, timezone
import json
import os
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import padding

SCOPE = "https://www.googleapis.com/auth/androidpublisher"
DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token"
DEFAULT_PACKAGE_NAME = "app.familyphone"
SUBSCRIPTION_PRODUCT_ID = "family_phone_household"

_ACTIVE_STATES = frozenset(
    {
        "SUBSCRIPTION_STATE_ACTIVE",
        "SUBSCRIPTION_STATE_IN_GRACE_PERIOD",
        "SUBSCRIPTION_STATE_CANCELED",
    }
)
_CANCELLED_STATES = frozenset(
    {
        "SUBSCRIPTION_STATE_CANCELED",
        "SUBSCRIPTION_STATE_EXPIRED",
        "SUBSCRIPTION_STATE_ON_HOLD",
        "SUBSCRIPTION_STATE_PAUSED",
    }
)
_EXPIRED_STATES = frozenset(
    {
        "SUBSCRIPTION_STATE_EXPIRED",
        "SUBSCRIPTION_STATE_ON_HOLD",
        "SUBSCRIPTION_STATE_PAUSED",
    }
)

_token_lock = threading.Lock()
_token_cache: dict[tuple[str, str], tuple[str, int]] = {}


_PLACEHOLDER_VALUES = frozenset({"PENDING_POPULATION", "PLACEHOLDER", "TODO"})


def _decode_sa_json(raw: str) -> dict | None:
    text = raw.strip()
    if not text or text in _PLACEHOLDER_VALUES:
        return None
    if not text.startswith("{"):
        try:
            text = base64.b64decode(text, validate=False).decode("utf-8").strip()
        except (ValueError, UnicodeDecodeError) as exc:
            raise ValueError("Invalid base64 Play service account JSON") from exc
    data = json.loads(text)
    return data if isinstance(data, dict) else None


def load_service_account(env=None) -> dict | None:
    source = os.environ if env is None else env
    for key in ("PLAY_SERVICE_ACCOUNT_JSON", "FAMILYPHONE_PLAY_SERVICE_ACCOUNT_JSON"):
        raw = (source.get(key) or "").strip()
        if raw and raw not in _PLACEHOLDER_VALUES:
            return _decode_sa_json(raw)
    for key in ("PLAY_SERVICE_ACCOUNT_FILE", "FAMILYPHONE_PLAY_SERVICE_ACCOUNT_FILE"):
        path = (source.get(key) or "").strip()
        if path:
            with open(path, "r", encoding="utf-8") as fh:
                return _decode_sa_json(fh.read())
    return None


def configured(env=None) -> bool:
    try:
        sa = load_service_account(env)
    except (OSError, ValueError):
        return False
    return bool(
        sa
        and isinstance(sa.get("client_email"), str)
        and sa["client_email"].strip()
        and isinstance(sa.get("private_key"), str)
        and sa["private_key"].strip()
    )


def rtdn_token(env=None) -> str:
    source = os.environ if env is None else env
    return (source.get("PLAY_RTDN_TOKEN") or "").strip()


def package_name(env=None) -> str:
    source = os.environ if env is None else env
    return (source.get("PLAY_PACKAGE_NAME") or "").strip() or DEFAULT_PACKAGE_NAME


def _b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def _parse_rfc3339(value: str) -> int:
    if not isinstance(value, str) or not value.strip():
        raise ValueError("Missing expiryTime in Play subscription response")
    text = value.strip()
    if text.endswith("Z"):
        text = text[:-1] + "+00:00"
    dt = datetime.fromisoformat(text)
    if dt.tzinfo is None:
        dt = dt.replace(tzinfo=timezone.utc)
    return int(dt.timestamp())


def get_access_token(sa: dict, *, now=None, opener=None) -> str:
    client_email = sa["client_email"].strip()
    private_key_pem = sa["private_key"].encode("utf-8")
    token_uri = (sa.get("token_uri") or DEFAULT_TOKEN_URI).strip()
    now_int = int(now() if callable(now) else (now if now is not None else time.time()))
    cache_key = (client_email, token_uri)

    with _token_lock:
        cached = _token_cache.get(cache_key)
        if cached and cached[1] - 60 > now_int:
            return cached[0]

    header = _b64url(json.dumps({"alg": "RS256", "typ": "JWT"}, separators=(",", ":")).encode("utf-8"))
    claims = _b64url(
        json.dumps(
            {
                "iss": client_email,
                "scope": SCOPE,
                "aud": token_uri,
                "iat": now_int,
                "exp": now_int + 3600,
            },
            separators=(",", ":"),
        ).encode("utf-8")
    )
    signing_input = f"{header}.{claims}".encode("ascii")
    key = serialization.load_pem_private_key(private_key_pem, password=None)
    sig = key.sign(signing_input, padding.PKCS1v15(), hashes.SHA256())
    assertion = f"{header}.{claims}.{_b64url(sig)}"

    body = urllib.parse.urlencode(
        {
            "grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
            "assertion": assertion,
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        token_uri,
        data=body,
        method="POST",
        headers={"Content-Type": "application/x-www-form-urlencoded"},
    )
    open_fn = opener or urllib.request.urlopen
    with open_fn(req, timeout=10) as resp:
        token_data = json.loads(resp.read().decode("utf-8"))

    access_token = token_data.get("access_token")
    if not isinstance(access_token, str) or not access_token:
        raise ValueError("Google OAuth token response missing access_token")
    expires_in = int(token_data.get("expires_in") or 3600)
    with _token_lock:
        _token_cache[cache_key] = (access_token, now_int + expires_in)
    return access_token


def verify_subscription(purchase_token: str, *, package=None, sa=None, now=None, opener=None) -> dict:
    if not isinstance(purchase_token, str) or not (16 <= len(purchase_token) <= 512) or purchase_token.strip() != purchase_token:
        raise ValueError("Invalid Play purchase token")
    service_account = sa if sa is not None else load_service_account()
    if not service_account:
        raise ValueError("Play service account is not configured")
    pkg = (package or package_name()).strip()
    now_int = int(now() if callable(now) else (now if now is not None else time.time()))
    token = get_access_token(service_account, now=now_int, opener=opener)

    quoted_pkg = urllib.parse.quote(pkg, safe="")
    quoted_tok = urllib.parse.quote(purchase_token, safe="")
    url = (
        f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/"
        f"{quoted_pkg}/purchases/subscriptionsv2/tokens/{quoted_tok}"
    )
    req = urllib.request.Request(
        url,
        method="GET",
        headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
    )
    open_fn = opener or urllib.request.urlopen
    try:
        with open_fn(req, timeout=10) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        raise ValueError(f"Google Play verification failed ({exc.code})") from exc

    state = str(payload.get("subscriptionState") or "")
    line_items = payload.get("lineItems")
    if not isinstance(line_items, list) or not line_items:
        raise ValueError("Play subscription response missing lineItems")
    item = next(
        (li for li in line_items if isinstance(li, dict) and li.get("productId") == SUBSCRIPTION_PRODUCT_ID),
        None,
    )
    if item is None:
        item = line_items[0]
    product_id = str(item.get("productId") or "")
    offer = item.get("offerDetails") if isinstance(item.get("offerDetails"), dict) else {}
    base_plan_id = str(offer.get("basePlanId") or "")
    if base_plan_id not in ("monthly", "annual"):
        base_plan_id = "monthly" if "month" in base_plan_id.lower() else "annual" if "year" in base_plan_id.lower() or "annual" in base_plan_id.lower() else ""
    expiry = _parse_rfc3339(item.get("expiryTime", ""))
    auto_renew_plan = item.get("autoRenewingPlan") if isinstance(item.get("autoRenewingPlan"), dict) else {}
    auto_renew = bool(auto_renew_plan.get("autoRenewEnabled", False))

    return {
        "active": state in _ACTIVE_STATES and expiry > now_int,
        "subscriptionState": state,
        "productId": product_id,
        "basePlanId": base_plan_id,
        "expiryTime": expiry,
        "autoRenew": auto_renew,
        "cancelled": state in _CANCELLED_STATES,
        "expired": state in _EXPIRED_STATES or expiry <= now_int,
    }


def parse_rtdn_push(payload: dict) -> dict | None:
    if type(payload) is not dict:
        raise ValueError("Invalid RTDN payload")
    message = payload.get("message")
    if type(message) is not dict:
        raise ValueError("Missing Pub/Sub message")
    encoded = message.get("data")
    if not isinstance(encoded, str) or not encoded.strip():
        raise ValueError("Missing Pub/Sub message.data")
    try:
        decoded = json.loads(base64.b64decode(encoded, validate=True).decode("utf-8"))
    except (ValueError, UnicodeDecodeError) as exc:
        raise ValueError("Malformed base64 JSON in Pub/Sub message.data") from exc
    if type(decoded) is not dict:
        raise ValueError("Decoded RTDN notification must be an object")

    pkg = str(decoded.get("packageName") or "")
    if "testNotification" in decoded:
        return {"kind": "test", "packageName": pkg}

    sub = decoded.get("subscriptionNotification")
    if type(sub) is dict:
        notif_type = sub.get("notificationType")
        purchase_token = sub.get("purchaseToken")
        subscription_id = str(sub.get("subscriptionId") or "")
        if type(notif_type) is not int or not isinstance(purchase_token, str) or not purchase_token.strip():
            raise ValueError("Invalid subscriptionNotification fields")
        return {
            "kind": "subscription",
            "packageName": pkg,
            "notificationType": notif_type,
            "purchaseToken": purchase_token.strip(),
            "subscriptionId": subscription_id,
        }

    raise ValueError("Unsupported RTDN notification type")
