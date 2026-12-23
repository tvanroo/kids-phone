"""Encrypted KidsPhone.family.v1 transfers between hosted and self-hosted households."""
import base64
import hashlib
import json
import time
import secrets
from copy import deepcopy

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives.ciphers.aead import AESGCM

from . import directory, studio
from .policy import PORTABLE_OVERRIDES, validate_portable_overrides, Household, initial, require, valid_app_package, child_settings

FORMAT = b"KidsPhone.family.v1"


def eligible(h, uid):
    return not h.tickets and h.state == dict(initial(uid), ownerGrant=uid)


def _key(phrase,salt):
    require(type(phrase) is str and 15<=len(phrase)<=256 and phrase.strip())
    return hashlib.scrypt(phrase.encode(),salt=FORMAT+salt,dklen=32,n=2**17,r=8,p=1,maxmem=192*1024**2)


def prepare(uid, blob, phrase):
    """Run in an executor. Only a fully validated replacement leaves this function."""
    require(type(blob) is str and len(blob)<=1400000)
    raw=base64.b64decode(blob,validate=True)
    require(44<=len(raw)<=1024*1024+44)
    key=_key(phrase,raw[:16])
    try:
        data=json.loads(AESGCM(key).decrypt(raw[16:28],raw[28:],FORMAT))
    except (InvalidTag,RecursionError) as exc:
        raise ValueError("Invalid backup") from exc
    require(type(data) is dict and set(data)<={"children","contacts","customGroups","people","memberships","studio","country"})
    children=data["children"]
    contacts=data["contacts"]
    cards=data.get("people",[])
    groups=data.get("customGroups",[])
    memberships=data.get("memberships",[])
    require(all(type(v) is list for v in (children,contacts,cards,groups,memberships)))
    require(len(children)<=100 and len(contacts)+len(cards)<=1000 and len(groups)<=32)
    h=Household(dict(initial(uid),ownerGrant=uid))
    state=h.state

    def edit(**args):
        h.admin(uid,"directory",dict(expectedRevision=state["revision"],**args))

    if "country" in data:
        edit(action="country",country=data["country"])
    for name in groups:
        edit(action="group",name=name)
    for child in children:
        require(set(child)=={"name","profile","overrides"} and type(child["overrides"]) is dict)
        overrides=child["overrides"]
        validate_portable_overrides(child["overrides"])
        require(child["name"].strip() not in state["children"])
        if "vpn" in overrides:
            require(overrides["vpn"]=="" or valid_app_package(overrides["vpn"]))
        h.admin(uid,"child",child)
    # Hosted logins cannot be matched to HA users. Import numbered cards as contacts only.
    skipped=0
    for card in cards:
        require(set(card)=={"child","name","number","address","email"})
        require(card["child"] is None or card["child"] in state["children"])
        if card["number"]:
            contacts.append(dict(child=None,name=card["name"],number=card["number"],address=card["address"]))
        else:
            skipped+=1
    for item in contacts:
        require(set(item)=={"child","name","number","address"} and children)
        target=item["child"]
        edit(**dict(item,action="save",family=target is None,
                    child=children[0]["name"] if target is None else target))
    entries=directory.book(state)["entries"]
    lookup={(e["child"],e["number"]):e for e in entries}
    for target,number,values in memberships:
        require(type(values) is dict)
        entry=lookup.pop((target,number))
        for child,names in values.items():
            require(child in state["children"] and target in (None,child))
            require(type(names) is list and len(names)<=32 and set(names)<=set(directory.book(state)["groups"]))
        entry["memberships"]=values
    plan=data.get("studio")
    if plan is not None:
        studio.validate(plan,state)
        state["studio"]=plan
    # In HA, "Parents" additionally confers the built-in parents audience.
    # Hosted group membership alone never proves that a contact is a parent.
    lists=[names for entry in entries for names in entry["memberships"].values()]
    if plan:
        lists.extend(item["value"] for item in plan["policies"]["contacts"].values())
    renamed=None
    if any("Parents" in names for names in lists):
        used={g.casefold() for g in directory.book(state)["groups"]}
        renamed=next(n for n in ["Imported parents"]+[f"Imported parents {i}" for i in range(2,34)]
                     if n.casefold() not in used)
        for names in lists:
            names[:]=[renamed if name=="Parents" else name for name in names]
        edit(action="group",name=renamed)
        if plan:
            studio.validate(plan,state)
    state["revision"]+=1
    state["events"]=[dict(at=int(time.time()),actor=uid,operation="import_family")]
    summary=dict(children=list(state["children"]),contacts=len(entries),skipped=skipped,
                 periods=len(plan["periods"]) if plan else 0,renamed=renamed)
    count=sum(len(child["overrides"].get("breaks",[])) for child in state["children"].values())
    if count:
        summary["weeklyBreaks"]=count
    return state,summary


def can_export(h,uid):
    state=h.state
    return bool(state and state.get("ownerGrant")==uid and state["children"]
                and "restoreHold" not in state and not state.get("restorePending"))


class UnsupportedSettings(ValueError):
    """Fixed descriptions only. Never include values from the source household."""


def export_family(home,phrase):
    """Build an allowlisted hosted settings file. Never serialize the HA store."""
    require(home["children"] and "restoreHold" not in home and not home.get("restorePending"))
    if home.get("textPlans"):
        raise UnsupportedSettings("Legacy texting rules cannot move to hosted management. Keep this household in Home Assistant.")
    defaults=initial("owner")["profiles"]
    children=[]
    for name,c in home["children"].items():
        profile=c["profile"]
        if profile not in defaults:
            raise UnsupportedSettings("A child uses a custom starter profile that hosted management cannot apply.")
        base=defaults[profile]
        actual=child_settings({"breaks":[],**home["profiles"][profile]},c["overrides"])
        # Flatten portable edits to starter profiles into each child's overrides.
        # Refuse to drop an active restriction the hosted format cannot represent.
        overrides={k:actual[k] for k in PORTABLE_OVERRIDES if k in c["overrides"] or actual[k]!=base[k]}
        if "vpn" in overrides or "dns" in overrides:
            overrides.update(dns=actual["dns"],vpn=actual["vpn"])
            require(not actual["vpn"] or valid_app_package(actual["vpn"]))
            labels=actual["dns"].split(".")
            require(len(actual["dns"])<=253 and all(len(s)<=63 and not s.startswith("-")
                    and not s.endswith("-") for s in labels))
        schedule=actual["requests"]["schedule"]
        if schedule!=base["requests"]["schedule"] or "schedule" in c["overrides"].get("requests",{}):
            if schedule["minutes"]>60:
                raise UnsupportedSettings("Schedule requests must be limited to 60 minutes before transfer.")
            overrides["requests"]={"schedule":{key:schedule[key] for key in ("enabled","minutes","expires","cooldown")}}
        projected=child_settings(base,overrides)
        inactive={"weekday","weekend","individual","appMinutes","warnings","bonus"}
        changed={k for k in actual.keys()-inactive if actual[k]!=projected.get(k)}
        if changed:
            labels={"breaks":"weekly breaks","school":"school rules","zones":"location rules",
                    "requests":"request settings","media":"message attachments","staleMinutes":"report timing"}
            unsupported=", ".join(sorted({labels.get(k,"advanced restrictions") for k in changed}))
            raise UnsupportedSettings("Hosted management cannot preserve "+unsupported+". Keep this household in Home Assistant.")
        children.append(dict(name=name,profile=profile,overrides=overrides))

    book=directory.book(home)
    custom=[g for g in book["groups"] if g not in directory.book({})["groups"]]
    entries={(e["child"],e["number"]):e for e in book["entries"]}
    contacts=[]
    memberships=[]
    def add(child,number):
        item=entries.get((child,number),{})
        contacts.append(dict(child=child,number=number,name=item.get("name",number),address=item.get("address","")))
        memberships.append([child,number,item.get("memberships",{})])
    for number in home["family"]:
        add(None,number)
    for name,c in home["children"].items():
        for number in c["numbers"]:
            require(number not in home["family"])
            add(name,number)
    plan=deepcopy(home.get("studio"))
    if plan is not None:
        # HA's built-in parents audience follows each child's Parents group.
        # Hosted parent accounts do not travel with the archive.
        for policy in plan["policies"]["contacts"].values():
            policy["value"]=list(dict.fromkeys("Parents" if g=="parents" else g for g in policy["value"]))
        studio.validate(plan,home)
    raw=json.dumps(dict(**({"country":book["country"]} if "country" in book else {}),
                        children=children,contacts=contacts,customGroups=custom,
                        studio=plan,memberships=memberships)).encode()
    require(len(raw)<=1024*1024)
    salt,nonce=secrets.token_bytes(16),secrets.token_bytes(12)
    data=AESGCM(_key(phrase,salt)).encrypt(nonce,raw,FORMAT)
    return base64.b64encode(salt+nonce+data).decode()
