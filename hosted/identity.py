"""Local staging identities. Session, invitation and recovery values are shown once."""
from contextlib import closing
import hashlib
import logging
import re
import secrets
import sqlite3

from custom_components.kids_phone.policy import require
from . import catalog, cfes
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
            id BLOB PRIMARY KEY, tenant TEXT, name TEXT, role TEXT, expires INTEGER, UNIQUE(tenant,name));
        CREATE TABLE IF NOT EXISTS failures (name TEXT, at INTEGER);
        CREATE TABLE IF NOT EXISTS recovery_tokens (
            id BLOB PRIMARY KEY, name TEXT, expires INTEGER);
        """)
        cols = {row[1] for row in con.execute("PRAGMA table_info(parents)")}
        if "email" not in cols:
            con.execute("ALTER TABLE parents ADD COLUMN email TEXT NOT NULL DEFAULT ''")
        if "phone" not in cols:
            con.execute("ALTER TABLE parents ADD COLUMN phone TEXT NOT NULL DEFAULT ''")
        con.commit()


def digest(value):
    return hashlib.sha256(value.encode()).digest()


def derive(value, salt, length=64, *, minimum=8):
    require(type(value) is str and minimum <= len(value) <= 256 and value.strip())
    return hashlib.scrypt(value.encode(), salt=salt, dklen=length, n=2**17, r=8, p=1, maxmem=192*1024**2)


def username(data):
    name = data["name"].lower().strip()
    require(re.fullmatch("[a-z0-9][a-z0-9._-]{2,39}", name))
    return name


def identify(con, data, now):
    op = data["op"]
    con.execute("DELETE FROM failures WHERE at<=?", (now-300,))
    recovery = None
    email = ""
    phone = ""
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
        name = username(data)
        require(con.execute("SELECT count(*) FROM failures WHERE name=?", (name,)).fetchone()[0] < 5)
        row = con.execute(
            "SELECT name FROM parents WHERE name=?", (name,)
        ).fetchone()
        require(not row)
        email = clean_email(data.get("email", ""))
        phone = clean_phone(data.get("phone", ""))
        if email:
            require(not con.execute("SELECT 1 FROM parents WHERE email=?", (email,)).fetchone())
        if phone:
            require(not con.execute("SELECT 1 FROM parents WHERE phone=?", (phone,)).fetchone())
        if op == "join":
            invite = con.execute("DELETE FROM invites WHERE id=? AND name=? AND expires>? RETURNING tenant,role",
                                 (digest(data["code"]), name, now)).fetchone()
            require(invite)
            tenant, role = invite
        else:
            tenant, role = secrets.token_hex(24), "owner"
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
    return name, tenant, role, key, recovery, email, phone


def dispatch(db, cookie, data, now, hosts=(), *, mailer=None, play_verifier=None):
    op = data["op"]
    pending_mail = None
    welcome_mail = None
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
            name,tenant,role,key,recovery,account_email,account_phone = identify(con,data,now)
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
            if op in ("invite","remove","link","unlink","export") and "period" in data:
                current = transact(con,tenant,{"op":"read"},now)
                require(data["period"] == current["plan"]["id"])
            require(op != "tick")
            require(role == "owner" or op == "read" or role == "parent" and op in ("child","editChild","contact","editContact","removeContact","review","rules","network","parentContact","country","preferences","assign","policy","period","groups","addGroup","listing","parentAccess","withdrawAccess","scheduleDecision","requestDecision","quarantineDecision","saveWeeklyPolicies","deviceCommand"))
            if op == "deviceCommand" and data.get("command") == "remove_device_owner":
                require(role == "owner")
            needs_phrase = (
                (op == "parentAccess" and data.get("approve") is True)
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
                if data.get("parent") == name and data.get("number"):
                    try:
                        normalized = clean_phone(data["number"])
                    except ValueError:
                        normalized = ""
                    if normalized and not con.execute("SELECT 1 FROM parents WHERE phone=? AND name!=?", (normalized, name)).fetchone():
                        con.execute("UPDATE parents SET phone=? WHERE name=?", (normalized, name))
                        account_phone = normalized
            removed = None
            if op == "erase":
                # A paid household must finish cancellation before closing the account.
                current = transact(con,tenant,{"op":"read"},now)
                require(not current["available"] or current["plan"]["kind"]=="trial")
                require(data["period"] == current["plan"]["id"])
                salt,verifier = con.execute("SELECT salt,verifier FROM parents WHERE name=?", (name,)).fetchone()
                require(secrets.compare_digest(derive(data["phrase"],salt),verifier))
                from .phones import routes
                routes(con)
                con.execute("DELETE FROM sessions WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                con.execute("DELETE FROM failures WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                con.execute("DELETE FROM recovery_tokens WHERE name IN (SELECT name FROM parents WHERE tenant=?)",(tenant,))
                for table in ("invites","links","routes","parents","homes"):
                    con.execute(f"DELETE FROM {table} WHERE tenant=?",(tenant,))
                con.commit()
                return {"signedOut":True}, ""
            if op in ("link","unlink"):
                data = {"op":"read"}
            invite_parent = None
            if op in ("invite","remove"):
                target = username(data)
                require(name != target)
                if op == "invite":
                    invite_role = data["role"]
                    require(invite_role in ("parent","viewer"))
                    require(not con.execute("SELECT 1 FROM parents WHERE name=?", (target,)).fetchone())
                    full_name = str(data.get("fullName", "")).strip()
                    phone_number = str(data.get("number", "")).strip()
                    if invite_role == "parent" and (full_name or phone_number):
                        current = transact(con, tenant, {"op": "read"}, now)
                        require(current["available"])
                        contact_data = dict(
                            op="parentContact",
                            period=current["plan"]["id"],
                            revision=current["revision"],
                            parent=target,
                            name=full_name or target,
                            number=phone_number,
                            email=data.get("email", ""),
                            address=data.get("address", ""),
                        )
                        if data.get("suggestedCountry"):
                            contact_data["suggestedCountry"] = data["suggestedCountry"]
                        data = contact_data
                        invite_parent = target
                    else:
                        data = {"op":"read"}
                    invitation = secrets.token_urlsafe(32)
                    con.execute("INSERT OR REPLACE INTO invites VALUES(?,?,?,?,?)",
                                (digest(invitation),tenant,target,invite_role,now+DAY))
                else:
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
            result["catalog"]={**result["catalog"],**dict(con.execute("SELECT package,title FROM public_apps"))}
            result.update(user=name,role=role,accountEmail=account_email,accountPhone=account_phone,
                          emailRecovery=bool(mailer is not None or cfes.configured()))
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
            else:
                for field in ("events","quote","price"):
                    result.pop(field)
                result["plan"] = {"id":result["plan"]["id"]}
            con.commit()
            if welcome_mail is not None:
                sender = mailer if mailer is not None else (cfes.send_email if cfes.configured() else None)
                if sender is not None:
                    try:
                        sender(*welcome_mail)
                    except Exception as exc:
                        logging.warning("Welcome email failed (%s)", type(exc).__name__)
            return result,key
    if pending_mail is not None:
        sender = mailer if mailer is not None else (cfes.send_email if cfes.configured() else None)
        if sender is not None:
            sender(*pending_mail)
    return {"recoverySent": True}, None
