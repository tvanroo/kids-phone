"""Versioned portable family settings. Never export phone proofs, accounts or payment records."""
import base64
import json
import secrets

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from custom_components.kids_phone.policy import Household, initial, require
from .identity import derive

FORMAT = b"KidsPhone.family.v1"
FIELDS = {"apps","weekdayStart","weekendStart","end","texting"}


def seal(home, phrase):
    children = [{"name":name,"profile":child["profile"],"overrides":child["overrides"]}
                for name,child in home["children"].items()]
    entries = [{k:contact[k] for k in ("name","number","address","child")}
               for contact in home.get("directory",{}).get("entries",[])]
    raw = json.dumps({"children":children,"contacts":entries}).encode()
    require(len(raw)<=1024*1024)
    salt, nonce = secrets.token_bytes(16), secrets.token_bytes(12)
    data = AESGCM(derive(phrase,FORMAT+salt,32,minimum=15)).encrypt(nonce,raw,FORMAT)
    return base64.b64encode(salt+nonce+data).decode()


def open_settings(blob, phrase):
    raw = base64.b64decode(blob,validate=True)
    require(44<=len(raw)<=1024*1024+44)
    try:
        plain = AESGCM(derive(phrase,FORMAT+raw[:16],32,minimum=15)).decrypt(raw[16:28],raw[28:],FORMAT)
    except InvalidTag as exc:
        raise ValueError("Invalid archive") from exc
    data = json.loads(plain)
    require(set(data)=={"children","contacts"})
    children, contacts = data["children"], data["contacts"]
    require(type(children) is list and type(contacts) is list)
    engine = Household(initial("owner"))
    commands = []
    def apply(op, args):
        engine.admin("owner",op,args)
        commands.append((op,args))
    for child in children:
        require(set(child)=={"name","profile","overrides"} and type(child["overrides"]) is dict)
        require(set(child["overrides"])<=FIELDS and child["name"].strip() not in engine.state["children"])
        apply("child",child)
    for contact in contacts:
        require(set(contact)=={"name","number","address","child"} and children)
        target = contact["child"]
        args = dict(contact, action="save",family=target is None,child=children[0]["name"] if target is None else target,
                    expectedRevision=engine.state["revision"])
        apply("directory",args)
    return engine.state, commands
