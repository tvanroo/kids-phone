"""Local staging identities. Session, invitation and recovery values are shown once."""
from contextlib import closing
import hashlib
import logging
import re
import secrets
import sqlite3

from custom_components.kids_phone.policy import require
from . import app_icons, catalog, cfes, locations
from .service import transact, DAY

EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
PHONE_ALLOWED_RE = re.compile(r"^\+?[\d\s().-]+$")


def clean_email(raw):
    if raw is None:
        return ""
    require(isinstance(raw, str))
    value = raw.strip().lower()
    if not value:
        return ""
    require(len(value) <= 254 and EMAIL_RE.fullmatch(value) is not None)
    return value


def clean_phone(raw):
    if raw is None:
        return ""
    require(isinstance(raw, str))
    value = raw.strip()
    if not value:
        return ""
    require(len(value) <= 32 and PHONE_ALLOWED_RE.fullmatch(value) is not None)
    digits = re.sub(r"\D", "", value)
    require(7 <= len(digits) <= 15)
    if len(digits) == 10:
        return "+1" + digits
    if len(digits) == 11 and digits.startswith("1"):
        return "+" + digits
    return "+" + digits


def initialize(db):
    with closing(sqlite3.connect(db)) as con:
        con.executescript("""
        CREATE TABLE IF NOT EXISTS parents (
            name TEXT PRIMARY KEY, tenant TEXT, role TEXT, salt BLOB, verifier BLOB, recovery BLOB,
            email TEXT NOT NULL DEFAULT '', phone TEXT NOT NULL DEFAULT '');
        CREATE TABLE IF NOT EXISTS sessions (id BLOB PRIMARY KEY, name TEXT, expires INTEGER);
        CREATE TABLE IF NOT EXISTS invites (
            id BLOB PRIMARY KEY, tenant TEXT, name TEXT, role TEXT, expires INTEGER,
            email TEXT NOT NULL DEFAULT '', phone TEXT NOT NULL DEFAULT '',
            full_name TEXT NOT NULL DEFAULT '', open_name INTEGER NOT NULL DEFAULT 0,
            UNIQUE(tenant,name));
        CREATE TABLE IF NOT EXISTS failures (name TEXT, at INTEGER);
        CREATE TABLE IF NOT EXISTS recovery_tokens (
            id BLOB PRIMARY KEY, name TEXT, expires INTEGER);
        """)
        cols = {row[1] for row in con.execute("PRAGMA table_info(parents)")}
        if "email" not in cols:
            con.execute("ALTER TABLE parents ADD COLUMN email TEXT NOT NULL DEFAULT ''")
        if "phone" not in cols:
            con.execute("ALTER TABLE parents ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
        inv_cols = {row[1] for row in con.execute("PRAGMA table_info(invites)")}
        if "email" not in inv_cols:
            con.execute("ALTER TABLE invites ADD COLUMN email TEXT NOT NULL DEFAULT ''")
        if "phone" not in inv_cols:
            con.execute("ALTER TABLE invites ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
        if "full_name" not in inv_cols:
            con.execute("ALTER TABLE invites ADD COLUMN full_name TEXT NOT NULL DEFAULT ''")
        if "open_name" not in inv_cols:
            con.execute("ALTER TABLE invites ADD COLUMN open_name INTEGER NOT NULL DEFAULT 0")
        locations.ensure_table(con)
        app_icons.ensure_table(con)
        con.commit()


def resolve_session_tenant(db, cookie: str, now: int) -> str | None:
    if not isinstance(cookie, str) or not cookie.strip():
        return None
    with closing(sqlite3.connect(db)) as con:
        row = con.execute(
            "SELECT tenant FROM sessions JOIN parents USING(name) WHERE id=? AND expires>?",
            (digest(cookie.strip()), int(now)),
        ).fetchone()
    return str(row[0]) if row and row[0] else None


def digest(value):
    return hashlib.sha256(value.encode()).digest()


def derive(value, salt, length=64, *, minimum=8):
    require(type(value) is str and minimum <= len(value) <= 256 and value.strip())
    return hashlib.scrypt(value.encode(), salt=salt, dklen=length, n=2**17, r=8, p=1, maxmem=192*1024**2)


def username(data):
    name = data["name"].lower().strip()
    require(re.fullmatch("[a-z0-9][a-z0-9._-]{2,39}", name))
    return name


def _allocate_handle(con, seed: str) -> str:
    slug = re.sub(r"[^a-z0-9._-]+", ".", (seed or "").lower()).strip("._-")
    if not slug or not slug[0].isalnum():
        slug = "parent." + (slug or "member")
    if len(slug) < 3:
        slug = (slug + ".member")[:24]
    base = slug[:34].rstrip("._-")
    if not re.fullmatch(r"[a-z0-9][a-z0-9._-]{2,39}", base):
        base = "parent.member"
    candidate = base
    suffix = 2
    while (
        con.execute("SELECT 1 FROM parents WHERE name=?", (candidate,)).fetchone()
        or con.execute("SELECT 1 FROM invites WHERE name=?", (candidate,)).fetchone()
    ):
        candidate = f"{base[:34]}.{suffix}"
        suffix += 1
    return candidate


def identify(con, data, now):
    op = data["op"]
    con.execute("DELETE FROM failures WHERE at<=?", (now-300,))
    recovery = None
    email = ""
    phone = ""
    migrated_invite_name = None
    if op == "login":
        raw_id = str(data.get("identifier") or data.get("name") or "").strip()
        require(0 < len(raw_id) <= 254)
        row = None
        if "@" in raw_id:
            lookup_email = clean_email(raw_id)
            row = con.execute(
                "SELECT name,tenant,role,salt,verifier,recovery,email,phone FROM parents WHERE email=?",
                (lookup_email,),
            ).fetchone()
        else:
            row = con.execute(
                "SELECT name,tenant,role,salt,verifier,recovery,email,phone FROM parents WHERE name=?",
                (raw_id.lower(),),
            ).fetchone()
            if not row:
                try:
                    lookup_phone = clean_phone(raw_id)
                except ValueError:
                    lookup_phone = ""
                if lookup_phone:
                    row = con.execute(
                        "SELECT name,tenant,role,salt,verifier,recovery,email,phone FROM parents WHERE phone=?",
                        (lookup_phone,),
                    ).fetchone()
        name = row[0] if row else raw_id.lower()[:64]
        require(con.execute("SELECT count(*) FROM failures WHERE name=?", (name,)).fetchone()[0] < 5)
        check = derive(data["phrase"], row[3] if row else bytes(16))
        valid = row and secrets.compare_digest(check, row[4])
        if not valid:
            con.execute("INSERT INTO failures VALUES(?,?)", (name, now))
            con.commit()
            raise ValueError("Invalid account")
        tenant, role, email, phone = row[1], row[2], row[6], row[7]
    elif op in ("register", "join"):
        raw_identifier = str(data.get("name") or data.get("identifier") or "").strip()
        email = clean_email(data.get("email", ""))
        phone = clean_phone(data.get("phone", ""))
        if "@" in raw_identifier:
            parsed_email = clean_email(raw_identifier)
            email = email or parsed_email
            name = _allocate_handle(con, parsed_email.split("@", 1)[0])
        elif raw_identifier and not re.fullmatch(r"[a-z0-9][a-z0-9._-]{2,39}", raw_identifier.lower()):
            parsed_phone = clean_phone(raw_identifier)
            phone = phone or parsed_phone
            name = _allocate_handle(con, "parent." + re.sub(r"\D", "", parsed_phone)[-4:])
        elif not raw_identifier and op == "join":
            seed = email.split("@", 1)[0] if email else ("parent." + re.sub(r"\D", "", phone)[-4:] if phone else "parent")
            name = _allocate_handle(con, seed)
        else:
            name = username({"name": raw_identifier})
        require(con.execute("SELECT count(*) FROM failures WHERE name=?", (name,)).fetchone()[0] < 5)
        row = con.execute(
            "SELECT name FROM parents WHERE name=?", (name,)
        ).fetchone()
        require(not row)
        if op == "join":
            inv_row = con.execute(
                "SELECT tenant, role, name, email, phone, open_name FROM invites WHERE id=? AND expires>?",
                (digest(data["code"]), now),
            ).fetchone()
            require(inv_row)
            tenant, role, inv_target, inv_email, inv_phone, open_name = inv_row
            if not open_name:
                require(inv_target == name)
            else:
                if inv_email and not email:
                    email = inv_email
                if inv_phone and not phone:
                    phone = inv_phone
                if inv_target != name:
                    migrated_invite_name = inv_target
            con.execute("DELETE FROM invites WHERE id=?", (digest(data["code"]),))
        else:
            tenant, role = secrets.token_hex(24), "owner"
        if email:
            require(not con.execute("SELECT 1 FROM parents WHERE email=?", (email,)).fetchone())
        if phone:
            require(not con.execute("SELECT 1 FROM parents WHERE phone=?", (phone,)).fetchone())
        salt = secrets.token_bytes(16)
        recovery_secret = secrets.token_urlsafe(32)
        if not email:
            recovery = recovery_secret
        con.execute("INSERT INTO parents (name,tenant,role,salt,verifier,recovery,email,phone) VALUES(?,?,?,?,?,?,?,?)",
                    (name, tenant, role, salt, derive(data["phrase"], salt), digest(recovery_secret), email, phone))
    else:
        name = username(data)
        require(con.execute("SELECT count(*) FROM failures WHERE name=?", (name,)).fetchone()[0] < 5)
        row = con.execute(
            "SELECT name,tenant,role,salt,verifier,recovery,email,phone FROM parents WHERE name=?", (name,)
        ).fetchone()
        valid = op == "recover" and row and secrets.compare_digest(digest(data["code"]), row[5])
        if not valid:
            con.execute("INSERT INTO failures VALUES(?,?)", (name, now))
            con.commit()
            raise ValueError("Invalid account")
        tenant, role, email, phone = row[1], row[2], row[6], row[7]
        recovery_secret = secrets.token_urlsafe(32)
        if not email:
            recovery = recovery_secret
        salt = secrets.token_bytes(16)
        con.execute("UPDATE parents SET salt=?,verifier=?,recovery=? WHERE name=?",
                    (salt, derive(data["phrase"], salt), digest(recovery_secret), name))
        con.execute("DELETE FROM sessions WHERE name=?", (name,))
        con.execute("DELETE FROM recovery_tokens WHERE name=?", (name,))
        if role == "owner":
            con.execute("DELETE FROM invites WHERE tenant=?", (tenant,))
    con.execute("DELETE FROM failures WHERE name=?", (name,))
    key = secrets.token_urlsafe(32)
    con.execute("INSERT INTO sessions VALUES(?,?,?)", (digest(key), name, now+12*3600))
    return name, tenant, role, key, recovery, email, phone, migrated_invite_name


def dispatch(db, cookie, data, now, hosts=(), *, mailer=None, play_verifier=None):
    op = data["op"]
    pending_mail = None
    welcome_mail = None
    invite_mail = None
    invite_meta = None
    with closing(sqlite3.connect(db,isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        con.execute("DELETE FROM sessions WHERE expires<=?",(now,))
        con.execute("DELETE FROM invites WHERE expires<=?",(now,))
        con.execute("DELETE FROM recovery_tokens WHERE expires<=?",(now,))
        key = recovery = invitation = None
        account_email = ""
        account_phone = ""
        reset_done = False
        if op == "requestRecovery":
            identifier = str(data.get("identifier") or data.get("email") or data.get("name") or "").strip().lower()
            require(0 < len(identifier) <= 254)
            con.execute("DELETE FROM failures WHERE at<=?", (now-300,))
            rl_key = "reset:" + identifier
            require(con.execute("SELECT count(*) FROM failures WHERE name=?", (rl_key,)).fetchone()[0] < 5)
            con.execute("INSERT INTO failures VALUES(?,?)", (rl_key, now))
            if "@" in identifier:
                row = con.execute("SELECT name,email FROM parents WHERE email=?", (identifier,)).fetchone()
            else:
                row = con.execute("SELECT name,email FROM parents WHERE name=?", (identifier,)).fetchone()
                if not row:
                    try:
                        lookup_phone = clean_phone(identifier)
                    except ValueError:
                        lookup_phone = ""
                    if lookup_phone:
                        row = con.execute("SELECT name,email FROM parents WHERE phone=?", (lookup_phone,)).fetchone()
            if row and row[1] and hosts:
                target_name, target_email = row
                token = secrets.token_urlsafe(32)
                con.execute("DELETE FROM recovery_tokens WHERE name=?", (target_name,))
                con.execute("INSERT INTO recovery_tokens (id,name,expires) VALUES(?,?,?)",
                            (digest(token), target_name, now + 900))
                reset_url = f"{hosts[0].rstrip('/')}/?reset={token}"
                subject = "Reset your Family Phone passphrase"
                text = (
                    f"Someone requested a passphrase reset for your Family Phone account ({target_name}).\n\n"
                    f"Open this link within 15 minutes to choose a new passphrase:\n{reset_url}\n\n"
                    "If you did not request this, you can safely ignore this email."
                )
                pending_mail = (target_email, subject, text)
            con.commit()
        elif op in ("register","join","login","recover"):
            name,tenant,role,key,recovery,account_email,account_phone,migrated_inv = identify(con,data,now)
            if migrated_inv and migrated_inv != name:
                home_row = con.execute("SELECT state FROM homes WHERE tenant=?", (tenant,)).fetchone()
                if home_row:
                    import json as _json
                    st = _json.loads(home_row[0])
                    cards = st.get("home", {}).get("cards", {})
                    if "parent:" + migrated_inv in cards and "parent:" + name not in cards:
                        cards["parent:" + name] = cards.pop("parent:" + migrated_inv)
                        con.execute("INSERT OR REPLACE INTO homes VALUES(?,?)", (tenant, _json.dumps(st)))
            if op == "register" and account_email and hosts:
                portal_url = f"{hosts[0].rstrip('/')}/"
                welcome_mail = (
                    account_email,
                    "Your Family Phone web console link",
                    f"Welcome to Family Phone! Your household account ({name}) is ready.\n\n"
                    f"Bookmark your web console link:\n{portal_url}\n\n"
                    "You can sign in anytime using your username, email address, or mobile number (if added).\n"
                    "Tip: On iPhone or Android, open the link in Safari or Chrome and tap 'Add to Home Screen' for app-like access."
                )
            op = "trial" if op == "register" else "read"
            data = {"op":op}
        elif op == "completeRecovery":
            token = str(data.get("token", "")).strip()
            require(len(token) >= 16)
            found = con.execute(
                "DELETE FROM recovery_tokens WHERE id=? AND expires>? RETURNING name",
                (digest(token), now),
            ).fetchone()
            require(found)
            name = found[0]
            row = con.execute("SELECT tenant,role,email,phone FROM parents WHERE name=?", (name,)).fetchone()
            require(row)
            tenant, role, account_email, account_phone = row
            salt = secrets.token_bytes(16)
            new_recovery = secrets.token_urlsafe(32)
            con.execute("UPDATE parents SET salt=?,verifier=?,recovery=? WHERE name=?",
                        (salt, derive(data["phrase"], salt), digest(new_recovery), name))
            con.execute("DELETE FROM sessions WHERE name=?", (name,))
            con.execute("DELETE FROM recovery_tokens WHERE name=?", (name,))
            con.execute("DELETE FROM failures WHERE name=?", (name,))
            if role == "owner":
                con.execute("DELETE FROM invites WHERE tenant=?", (tenant,))
            key = secrets.token_urlsafe(32)
            con.execute("INSERT INTO sessions VALUES(?,?,?)", (digest(key), name, now + 12 * 3600))
            reset_done = True
            op = "read"
            data = {"op": "read"}
        else:
            who = con.execute("SELECT name,tenant,role,email,phone FROM sessions JOIN parents USING(name) WHERE id=?",
                              (digest(cookie),)).fetchone()
            if op == "logout" or not who:
                con.execute("DELETE FROM sessions WHERE id=?", (digest(cookie),))
                con.commit()
                return {"signedOut": True}, ""
            name,tenant,role,account_email,account_phone = who
        if op == "requestRecovery":
            pass
        else:
            if op == "setEmail":
                account_email = clean_email(data.get("email", ""))
                require(account_email != "")
                require(not con.execute("SELECT 1 FROM parents WHERE email=? AND name!=?", (account_email, name)).fetchone())
                con.execute("UPDATE parents SET email=? WHERE name=?", (account_email, name))
                op = "read"
                data = {"op": "read"}
            elif op == "setPhone":
                account_phone = clean_phone(data.get("phone", ""))
                require(account_phone != "")
                require(not con.execute("SELECT 1 FROM parents WHERE phone=? AND name!=?", (account_phone, name)).fetchone())
                con.execute("UPDATE parents SET phone=? WHERE name=?", (account_phone, name))
                op = "read"
                data = {"op": "read"}
            elif op == "setAccountContact":
                next_email = account_email
                next_phone = account_phone
                if "email" in data:
                    raw_e = str(data.get("email") or "").strip()
                    next_email = clean_email(raw_e) if raw_e else ""
                    if next_email:
                        require(not con.execute("SELECT 1 FROM parents WHERE email=? AND name!=?", (next_email, name)).fetchone())
                if "phone" in data:
                    raw_p = str(data.get("phone") or "").strip()
                    next_phone = clean_phone(raw_p) if raw_p else ""
                    if next_phone:
                        require(not con.execute("SELECT 1 FROM parents WHERE phone=? AND name!=?", (next_phone, name)).fetchone())
                require(bool(next_email or next_phone))
                con.execute("UPDATE parents SET email=?, phone=? WHERE name=?", (next_email, next_phone, name))
                account_email, account_phone = next_email, next_phone
                op = "read"
                data = {"op": "read"}
            if op in ("invite","remove","link","unlink","export") and "period" in data:
                current = transact(con,tenant,{"op":"read"},now)
                require(data["period"] == current["plan"]["id"])
            require(op != "tick")
            require(
                role == "owner"
                or op in ("read", "locationHistory")
                or (
                    role == "parent"
                    and op in (
                        "child","editChild","contact","editContact","removeContact","review","rules",
                        "network","parentContact","country","preferences","assign","policy","period",
                        "groups","addGroup","listing","parentAccess","withdrawAccess","scheduleDecision",
                        "requestDecision","quarantineDecision","saveWeeklyPolicies","deviceCommand",
                        "locateNow","copyChildSettings","setSchoolZone","dismissSchoolAlert","setParentPin",
                    )
                )
            )
            if op == "deviceCommand" and data.get("command") == "remove_device_owner":
                require(role == "owner")
            needs_phrase = (
                (op == "parentAccess" and data.get("approve") is True)
                or op == "setParentPin"
                or (op == "deviceCommand" and data.get("command") in ("unlock_parent_mode", "set_recovery_pin", "release_kiosk", "remove_device_owner"))
            )
            if needs_phrase:
                con.execute("DELETE FROM failures WHERE at<=?", (now-300,))
                require(con.execute("SELECT count(*) FROM failures WHERE name=?", (name,)).fetchone()[0] < 5)
                salt, verifier = con.execute("SELECT salt,verifier FROM parents WHERE name=?", (name,)).fetchone()
                if not secrets.compare_digest(derive(data["phrase"],salt),verifier):
                    con.execute("INSERT INTO failures VALUES(?,?)",(name,now))
                    con.commit()
                    raise ValueError("Invalid account")
                data = {k:v for k,v in data.items() if k != "phrase"}
            if op == "parentContact":
                require(role == "owner" or data["parent"] == name)
                if data.get("parent") == name:
                    if data.get("number"):
                        try:
                            normalized = clean_phone(data["number"])
                        except ValueError:
                            normalized = ""
                        if normalized and not con.execute("SELECT 1 FROM parents WHERE phone=? AND name!=?", (normalized, name)).fetchone():
                            con.execute("UPDATE parents SET phone=? WHERE name=?", (normalized, name))
                            account_phone = normalized
                    if data.get("email"):
                        try:
                            norm_email = clean_email(data["email"])
                        except ValueError:
                            norm_email = ""
                        if norm_email and not con.execute("SELECT 1 FROM parents WHERE email=? AND name!=?", (norm_email, name)).fetchone():
                            con.execute("UPDATE parents SET email=? WHERE name=?", (norm_email, name))
                            account_email = norm_email
            removed = None
            if op == "erase":
                # A paid household must finish cancellation before closing the account.
                current = transact(con,tenant,{"op":"read"},now)
                require(not current["available"] or current["plan"]["kind"]=="trial")
                require(data["period"] == current["plan"]["id"])
                salt,verifier = con.execute("SELECT salt,verifier FROM parents WHERE name=?", (name,)).fetchone()
                require(secrets.compare_digest(derive(data["phrase"],salt),verifier))
                from .phones import routes
                from . import locations as _locations
                routes(con)
                _locations.ensure_table(con)
                con.execute("DELETE FROM sessions WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                con.execute("DELETE FROM failures WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                con.execute("DELETE FROM recovery_tokens WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                for table in ("invites","links","routes","location_points","school_alerts","parents","homes"):
                    con.execute(f"DELETE FROM {table} WHERE tenant=?",(tenant,))
                con.commit()
                return {"signedOut":True}, ""
            if op in ("link","unlink"):
                data = {"op":"read"}
            invite_parent = None
            if op in ("invite","remove"):
                if op == "invite":
                    invite_role = data["role"]
                    require(invite_role in ("parent","viewer"))
                    raw_name = str(data.get("name") or "").strip()
                    inv_email = clean_email(data.get("email", ""))
                    raw_phone = str(data.get("number") or data.get("phone") or "").strip()
                    full_name = str(data.get("fullName") or "").strip()[:64]
                    if "@" in raw_name and not inv_email:
                        inv_email = clean_email(raw_name)
                        raw_name = ""
                    elif raw_name and not re.fullmatch(r"[a-z0-9][a-z0-9._-]{2,39}", raw_name.lower()):
                        parsed_ph = clean_phone(raw_name)
                        if not raw_phone:
                            raw_phone = parsed_ph
                        raw_name = ""
                    require(bool(raw_name or inv_email or raw_phone))
                    inv_phone = ""
                    if raw_phone:
                        try:
                            inv_phone = clean_phone(raw_phone)
                        except ValueError:
                            if not raw_name and not inv_email:
                                raise
                    if inv_email:
                        require(not con.execute("SELECT 1 FROM parents WHERE email=?", (inv_email,)).fetchone())
                    if inv_phone:
                        require(not con.execute("SELECT 1 FROM parents WHERE phone=?", (inv_phone,)).fetchone())
                    if raw_name:
                        target = username({"name": raw_name})
                        require(name != target)
                        require(not con.execute("SELECT 1 FROM parents WHERE name=?", (target,)).fetchone())
                        open_name = 1 if (inv_email or inv_phone) else 0
                    else:
                        seed = (
                            inv_email.split("@", 1)[0]
                            if inv_email
                            else (full_name or ("parent." + re.sub(r"\D", "", inv_phone)[-4:]))
                        )
                        target = _allocate_handle(con, seed)
                        require(name != target)
                        open_name = 1
                    phone_for_card = raw_phone or inv_phone
                    if invite_role == "parent" and (full_name or phone_for_card or inv_email):
                        current = transact(con, tenant, {"op": "read"}, now)
                        require(current["available"])
                        contact_data = dict(
                            op="parentContact",
                            period=current["plan"]["id"],
                            revision=current["revision"],
                            parent=target,
                            name=full_name or inv_email or inv_phone or target,
                            number=phone_for_card,
                            email=inv_email,
                            address=data.get("address", ""),
                        )
                        if data.get("suggestedCountry"):
                            contact_data["suggestedCountry"] = data["suggestedCountry"]
                        data = contact_data
                        invite_parent = target
                    else:
                        data = {"op":"read"}
                    invitation = secrets.token_urlsafe(32)
                    con.execute(
                        "INSERT OR REPLACE INTO invites (id,tenant,name,role,expires,email,phone,full_name,open_name) "
                        "VALUES (?,?,?,?,?,?,?,?,?)",
                        (digest(invitation), tenant, target, invite_role, now + DAY, inv_email, inv_phone, full_name, open_name),
                    )
                    invite_meta = {"email": inv_email, "phone": inv_phone, "fullName": full_name, "target": target}
                    if inv_email and hosts:
                        join_url = f"{hosts[0].rstrip('/')}/?invite={invitation}"
                        role_desc = "co-parent" if invite_role == "parent" else "family viewer"
                        invite_mail = (
                            inv_email,
                            f"{name} invited you to Family Phone",
                            f"You’ve been invited to join {name}’s Family Phone household as a {role_desc}.\n\n"
                            f"Tap to accept and choose your passphrase (no username required — sign in with your email or phone):\n{join_url}\n\n"
                            f"One-use invitation code (expires in 24 hours): {invitation}\n",
                        )
                else:
                    target = username(data)
                    require(name != target)
                    removed_invite = con.execute("DELETE FROM invites WHERE tenant=? AND name=?",(tenant,target)).rowcount
                    removed_parent = con.execute("DELETE FROM parents WHERE name=? AND tenant=? AND role!='owner'",
                                                 (target,tenant)).rowcount
                    if removed_parent:
                        con.execute("DELETE FROM sessions WHERE name=?",(target,))
                        con.execute("DELETE FROM recovery_tokens WHERE name=?",(target,))
                    if removed_invite or removed_parent:
                        removed = target
                    data = {"op":"read"}
            parents = [row[0] for row in con.execute(
                "SELECT name FROM parents WHERE tenant=? AND role IN ('owner','parent') ORDER BY name", (tenant,))]
            tx_parents = sorted(set(parents) | {invite_parent}) if invite_parent else parents
            con.execute("CREATE TABLE IF NOT EXISTS public_apps (package TEXT PRIMARY KEY, title TEXT)")
            if op=="listing":
                current=transact(con,tenant,{"op":"read"},now)
                require(current["available"] and data["period"]==current["plan"]["id"])
                pkg=data["package"]
                if pkg not in current["catalog"] and not con.execute("SELECT 1 FROM public_apps WHERE package=?",(pkg,)).fetchone():
                    require(con.execute("SELECT count(*) FROM public_apps").fetchone()[0]<1000)
                    con.execute("INSERT INTO public_apps VALUES(?,?)",(pkg,catalog.verify(pkg)))
                data={"op":"read"}
            result = transact(con,tenant,data,now,hosts,parents=tx_parents,removed=removed,actor=name,play_verifier=play_verifier)
            owner_row = con.execute(
                "SELECT name, email FROM parents WHERE tenant=? AND role='owner' LIMIT 1",
                (tenant,),
            ).fetchone()
            owner_display = name
            if owner_row:
                oname, oemail = owner_row[0], owner_row[1] or ""
                owner_display = f"{oname} ({oemail})" if oemail and oemail != oname else oname
            full_plan = dict(result.get("plan") or {})
            result["catalog"]={**result["catalog"],**dict(con.execute("SELECT package,title FROM public_apps"))}
            result.update(
                user=name,
                role=role,
                accountEmail=account_email,
                accountPhone=account_phone,
                emailRecovery=bool(mailer is not None or cfes.configured()),
                planOwner=owner_display,
                planKind=full_plan.get("kind", "trial"),
                planLicensed=bool(result.get("available") and full_plan.get("kind") != "trial"),
                planSource=full_plan.get("source", ""),
                planEnd=full_plan.get("end", 0),
            )
            if role=="viewer":
                result.pop("suggestions",None)
                for child,rule in result["rules"].items():
                    for field in ("dns","vpn","parentDefaults","onlineMinutes","offlineMinutes"):
                        rule.pop(field,None)
                        result["children"][child]["overrides"].pop(field,None)
            if recovery:
                result["recovery"] = recovery
            if invitation:
                result["invitation"] = invitation
                if invite_meta:
                    result["inviteMeta"] = invite_meta
            if role == "owner":
                from .link import link
                if op=="link":
                    require(result["available"])
                if recovery or reset_done or op == "cancel":
                    op = "unlink"
                result.update(link(con,tenant,op,now))
                result["members"] = con.execute(
                    "SELECT name,role,0 FROM parents WHERE tenant=? UNION ALL "
                    "SELECT name,role,expires FROM invites WHERE tenant=?", (tenant,tenant)).fetchall()
                member_details = {}
                for p_name, p_email, p_phone in con.execute(
                    "SELECT name, email, phone FROM parents WHERE tenant=?", (tenant,)
                ).fetchall():
                    member_details[p_name] = {"email": p_email, "phone": p_phone, "fullName": ""}
                for i_name, i_email, i_phone, i_full in con.execute(
                    "SELECT name, email, phone, full_name FROM invites WHERE tenant=?", (tenant,)
                ).fetchall():
                    member_details[i_name] = {"email": i_email, "phone": i_phone, "fullName": i_full}
                result["memberDetails"] = member_details
            else:
                for field in ("events","quote","price"):
                    result.pop(field)
                result["plan"] = {"id":result["plan"]["id"]}
            con.commit()
            for outbound in (welcome_mail, invite_mail):
                if outbound is not None:
                    sender = mailer if mailer is not None else (cfes.send_email if cfes.configured() else None)
                    if sender is not None:
                        try:
                            sender(*outbound)
                        except Exception as exc:
                            logging.warning("Outbound email failed (%s)", type(exc).__name__)
            return result,key
    if pending_mail is not None:
        sender = mailer if mailer is not None else (cfes.send_email if cfes.configured() else None)
        if sender is not None:
            sender(*pending_mail)
    return {"recoverySent": True}, None
