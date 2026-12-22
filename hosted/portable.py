"""Versioned portable family settings. Never export phone proofs, accounts or payment records."""
import base64
import json
import secrets

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from custom_components.kids_phone.policy import Household, initial, require
from .identity import derive
from . import family, phones, studio

FORMAT = b"KidsPhone.family.v1"
FIELDS = {"apps","weekdayStart","weekendStart","end","texting","dns","vpn"}


def seal(home, phrase):
    children = [{"name":name,"profile":child["profile"],"overrides":child["overrides"]}
                for name,child in home["children"].items()]
    cards = home.get("cards", {})
    linked = {card["id"] for card in cards.values() if card.get("id")}
    people = [dict(child=key[6:] if key.startswith("child:") else None,
                   **{field:card[field] for field in ("name","number","email","address")})
              for key,card in cards.items()]
    entries = [{k:contact[k] for k in ("name","number","address","child")}
               for contact in home.get("directory",{}).get("entries",[]) if contact["id"] not in linked]
    groups = [[c["child"],c["number"],c["memberships"]] for c in studio.book(home)["entries"]]
    custom_groups=[name for name in studio.book(home)["groups"] if name not in studio.book({})["groups"]]
    country=studio.book(home).get("country")
    raw = json.dumps({**({"country":country} if country else {}),"children":children,"contacts":entries,"people":people,"customGroups":custom_groups,
                      "studio":home.get("studio"),"memberships":groups}).encode()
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
    country=data.pop("country",None)
    plan = data.pop("studio",None)
    custom_groups=data.pop("customGroups",[])
    require(type(custom_groups) is list and len(custom_groups)<=32)
    memberships = data.pop("memberships",[])
    require(type(memberships) is list)
    people = data.pop("people", [])
    require(type(people) is list)
    require(set(data)=={"children","contacts"})
    children, contacts = data["children"], data["contacts"]
    require(type(children) is list and type(contacts) is list)
    engine = Household(initial("owner"))
    commands = []
    def apply(op, args):
        engine.admin("owner",op,args)
        commands.append((op,args))
    if country is not None:
        apply("directory",dict(action="country",country=country,expectedRevision=engine.state["revision"]))
    for group in custom_groups:
        apply("directory",dict(action="group",name=group,expectedRevision=engine.state["revision"]))
    for child in children:
        require(set(child)=={"name","profile","overrides"} and type(child["overrides"]) is dict)
        if {"dns","vpn"} & child["overrides"].keys():
            phones.validate_network(child["overrides"].get("dns"),child["overrides"].get("vpn"))
        require(set(child["overrides"])<=FIELDS and child["name"].strip() not in engine.state["children"])
        apply("child",child)
    for card in people:
        require(set(card)=={"child","name","number","email","address"})
        target = card["child"]
        if target is None:
            # Never attach an imported contact to a login in the destination household.
            key = "saved:"+secrets.token_hex(16)
        else:
            require(target in engine.state["children"] and card["name"]==target)
            key = "child:"+target
        require(key not in engine.state.get("cards", {}))
        family.save(engine.state, key, card)
    for contact in contacts:
        require(set(contact)=={"name","number","address","child"} and children)
        target = contact["child"]
        args = dict(contact, action="save",family=target is None,child=children[0]["name"] if target is None else target,
                    expectedRevision=engine.state["revision"])
        apply("directory",args)
    if plan is not None:
        studio.validate(plan,engine.state)
        engine.state["studio"]=plan
    directory=studio.book(engine.state)
    lookup={(c["child"],c["number"]):c for c in directory["entries"]}
    for target,number,values in memberships:
        require(type(values) is dict)
        for child,groups in values.items():
            require(child in engine.state["children"] and target in (None,child) and
                    type(groups) is list and set(groups)<=set(directory["groups"]))
        require((target,number) in lookup)
        lookup.pop((target,number))["memberships"]=values
    return engine.state, commands
