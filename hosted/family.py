"""Linked family contacts in the hosted household transaction."""
import re
import secrets

from custom_components.kids_phone import directory
from custom_components.kids_phone.policy import Household, label, require
from . import phones


def roster(home, parents):
    people = {"child:"+name: name for name in home["children"]}
    people.update({"parent:"+name: name for name in parents})
    people.update({key:card["name"] for key,card in home.get("cards", {}).items() if key.startswith("saved:")})
    return {key: home.get("cards", {}).get(key, dict(name=name, number="", email="", address=""))
            for key, name in people.items()}


def save(home, key, data):
    cards = home.setdefault("cards", {})
    old = cards.pop(key, {})
    entries = home.setdefault("directory", directory.book(home))["entries"]
    numbers = set(home["family"])
    memberships = next((e["memberships"] for e in entries if e["id"]==old.get("id")), {})
    if old.get("number"):
        numbers.remove(old["number"])
        entries[:] = [c for c in entries if c["id"] != old["id"]]
    if data is not None:
        name = directory.clean(data["name"], 64)
        email = directory.clean(data.get("email", ""), 254)
        require(name and (not email or re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", email)))
        card = dict(name=name, email=email, address=directory.clean(data.get("address", ""), 160),
                    number=directory.clean(data.get("number", ""), 32))
        if card["number"]:
            card.update(directory.details(card))
            number = card["number"]
            require(number not in numbers and all(number not in child["numbers"]
                                                   for child in home["children"].values()))
            numbers.add(number)
            card["id"] = old.get("id") or secrets.token_hex(16)
            entries.append(dict(**card, child=None, memberships=memberships if number==old.get("number") else {}))
        cards[key] = card
    Household(home).admin("owner", "family", {"numbers":sorted(numbers)})


def child(con, tenant, state, data):
    home = state["home"]
    engine = Household(home)
    old = data.get("child") if data["op"] != "child" else None
    deleting = data["op"] == "deleteChild"
    if data["op"] != "child":
        require(old in home["children"])
    name = None if deleting else label(directory.clean(data["name"], 64))
    if name and name != old:
        require(all(k == old or k.casefold() != name.casefold() for k in home["children"]))
    if old and old != name:
        for device, record in list(home["devices"].items()):
            if record["child"] == old:
                if deleting:
                    engine.admin("owner", "revoke", {"device":device})
                else:
                    record["child"] = name
        for token, ticket in list(state.get("tickets", {}).items()):
            if ticket[0] == old:
                if deleting:
                    del state["tickets"][token]
                else:
                    ticket[0] = name
        phones.update_routes(con, tenant, state)
        for key, item in list(home.get("suggestions", {}).items()):
            if item["child"] == old:
                if deleting:
                    del home["suggestions"][key]
                else:
                    item["child"] = name
        entries = directory.book(home)["entries"]
        for entry in entries[:]:
            if entry["child"] == old:
                if deleting:
                    entries.remove(entry)
                    continue
                entry["child"] = name
            move(entry["memberships"], old, name)
        move(home.get("studio",{}).get("assignments",{}), old, name)
        for field in ("children", "approvalPeriods", "rewardRules", "textPlans"):
            move(home.get(field, {}), old, name)
        if deleting:
            save(home, "child:"+old, None)
            return
        move(home.get("cards", {}), "child:"+old, "child:"+name)
    engine.admin("owner", "child", dict(name=name, profile=data["profile"]))
    previous = home.get("cards", {}).get("child:"+name, {})
    save(home, "child:"+name, {**previous, **data, "name":name})


def move(mapping, old, new):
    if old in mapping:
        value = mapping.pop(old)
        if new is not None:
            mapping[new] = value
