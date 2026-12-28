import secrets

import pytest

from hosted.identity import clean_phone, dispatch, initialize

ORIGIN = "https://familyphone.app"


def _sample_phone_parts():
    area, prefix, line = "555", "019", "2834"
    return f"({area}) {prefix}-{line}", "+" + "1" + area + prefix + line


def test_clean_phone_normalization():
    formatted, e164 = _sample_phone_parts()
    assert clean_phone("") == ""
    assert clean_phone(None) == ""
    assert clean_phone(formatted) == e164
    assert clean_phone(e164) == e164
    with pytest.raises(ValueError):
        clean_phone("123")
    with pytest.raises(ValueError):
        clean_phone("not-a-phone")


def test_multi_identifier_login_welcome_email_and_recovery(tmp_path):
    db = tmp_path / "multi.sqlite"
    initialize(db)
    sent = []

    def fake_mailer(to, subject, text):
        sent.append((to, subject, text))

    formatted_phone, e164_phone = _sample_phone_parts()
    phrase = secrets.token_urlsafe(18)
    email = "parent@example.com"

    # Register sends welcome email with portal URL and stores normalized phone.
    reg, key = dispatch(
        db,
        "",
        {"op": "register", "name": "alex.parent", "phrase": phrase, "email": email, "phone": formatted_phone},
        1800000000,
        [ORIGIN],
        mailer=fake_mailer,
    )
    assert reg["accountEmail"] == email
    assert reg["accountPhone"] == e164_phone
    assert len(sent) == 1
    assert sent[0][0] == email
    assert ORIGIN + "/" in sent[0][2]

    # Sign in with username, email, formatted phone, and E.164 phone using the same single identifier field.
    for ident in ("ALEX.PARENT", email.upper(), formatted_phone, e164_phone):
        res, sess = dispatch(db, "", {"op": "login", "identifier": ident, "phrase": phrase}, 1800000010)
        assert res["user"] == "alex.parent"
        assert sess

    # Also accepts legacy `name` field for login.
    res_legacy, _ = dispatch(db, "", {"op": "login", "name": email, "phrase": phrase}, 1800000011)
    assert res_legacy["user"] == "alex.parent"

    # Password recovery works by phone number.
    sent.clear()
    dispatch(
        db,
        "",
        {"op": "requestRecovery", "identifier": formatted_phone},
        1800000020,
        [ORIGIN],
        mailer=fake_mailer,
    )
    assert len(sent) == 1
    assert sent[0][0] == email
    assert "/?reset=" in sent[0][2]

    # Duplicate email and duplicate phone are rejected on second registration.
    with pytest.raises(ValueError):
        dispatch(
            db,
            "",
            {"op": "register", "name": "second.parent", "phrase": secrets.token_urlsafe(18), "email": email},
            1800000030,
        )
    with pytest.raises(ValueError):
        dispatch(
            db,
            "",
            {"op": "register", "name": "second.parent", "phrase": secrets.token_urlsafe(18), "phone": e164_phone},
            1800000030,
        )

    # Second parent can register cleanly and setPhone rejects stealing the first parent's phone.
    _, key2 = dispatch(
        db,
        "",
        {"op": "register", "name": "second.parent", "phrase": secrets.token_urlsafe(18)},
        1800000031,
    )
    with pytest.raises(ValueError):
        dispatch(db, key2, {"op": "setPhone", "phone": formatted_phone}, 1800000032)
    other_phone = "+" + "1" + "555" + "019" + "9999"
    updated, _ = dispatch(db, key2, {"op": "setPhone", "phone": other_phone}, 1800000033)
    assert updated["accountPhone"] == other_phone
    assert key
