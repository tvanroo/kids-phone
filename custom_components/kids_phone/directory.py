"""Address book metadata. Only the established number lists confer approval."""
from copy import deepcopy
import re
import secrets


def check(condition):
    if not condition:
        raise ValueError("Invalid contact or stale request")


def clean(value, limit):
    check(isinstance(value, str) and value.isprintable() and len(value) <= limit)
    return value.strip()


def details(data):
    check(type(data) is dict)
    name = clean(data["name"], 64)
    number = re.sub(r"[ ().-]", "", clean(data["number"], 32))
    check(name and re.fullmatch(r"\+[1-9][0-9]{7,14}", number))
    return dict(name=name, number=number, address=clean(data.get("address", ""), 160))


def approved(state, child):
    return set(state["family"]) | set(state["children"][child]["numbers"])


def book(state):
    return state.get("directory", dict(groups=["Parents", "Relatives", "Friends", "School"], entries=[]))


def prune(state):
    # Raw list edits must never resurrect a previous contact's address or groups.
    if "directory" in state:
        entries = state["directory"]["entries"]
        entries[:] = [c for c in entries if c["number"] in (
            state["family"] if c["child"] is None else state["children"][c["child"]]["numbers"])]
    for key, c in list(state.get("suggestions", {}).items()):
        if c["number"] in approved(state, c["child"]):
            del state["suggestions"][key]


def change(state, args):
    check(args.get("expectedRevision") == state["revision"])
    data = deepcopy(book(state))
    action = args["action"]
    if action == "group":
        group = clean(args["name"], 32)
        check(group and len(data["groups"]) < 32)
        check(group.casefold() not in {g.casefold() for g in data["groups"]})
        data["groups"].append(group)
    elif action == "decline":
        del state["suggestions"][args["request"]]
        return
    else:
        child = args["child"]
        check(child in state["children"])
        entries = data["entries"]
        previous = next((c for c in entries if c["id"] == args.get("id")), None)
        check(previous is not None or args.get("id") is None)
        if previous:
            check(previous["child"] in (None, child))
        family = list(state["family"])
        local = list(state["children"][child]["numbers"])
        if previous:
            (family if previous["child"] is None else local).remove(previous["number"])
            entries.remove(previous)
        if action == "remove":
            check(previous is not None)
        else:
            check(action == "save" and type(args["family"]) is bool)
            item = details(args)
            number = item["number"]
            if "request" in args:
                suggestion = state["suggestions"][args["request"]]
                check(not previous and suggestion["child"] == child and number == suggestion["number"])
            shared = args["family"]
            if args.get("existing") is True:
                check(previous is None and "request" not in args)
                (family if shared else local).remove(number)
            check(number not in family and number not in local)
            if shared:
                check(all(number not in record["numbers"] for k, record in state["children"].items() if k != child))
            target = family if shared else local
            check(len(target) < 500)
            target.append(number)
            groups = args.get("groups", [])
            check(type(groups) is list and len(groups) <= 32 and all(g in data["groups"] for g in groups))
            memberships = previous["memberships"] if previous and shared and previous["number"] == number else {}
            memberships[child] = sorted(set(groups))
            item.update(id=previous["id"] if previous else secrets.token_hex(16),
                        child=None if shared else child, memberships=memberships)
            entries.append(item)
        state["family"] = sorted(family)
        state["children"][child]["numbers"] = sorted(local)
    state["directory"] = data


def waiting(state, child, number):
    return any(c["child"] == child and c["number"] == number
               for c in state.get("suggestions", {}).values())


def sync(state, child, body):
    """Child identity comes exclusively from the confirmed device record."""
    allowed = approved(state, child)
    pending = state.get("suggestions", {})
    if "suggestContact" in body:
        # Invalid drafts and a full queue must never interrupt policy sync.
        try:
            item = details(body["suggestContact"])
        except (KeyError, ValueError):
            item = None
        if (item and item["number"] not in allowed and not waiting(state, child, item["number"])
                and sum(c["child"] == child for c in pending.values()) < 20):
            pending[secrets.token_hex(16)] = dict(item, child=child)
            state["suggestions"] = pending
    contacts = {n: dict(number=n, name=n, address="") for n in sorted(allowed)}
    for c in book(state)["entries"]:
        if c["child"] in (None, child) and c["number"] in allowed:
            contacts[c["number"]] = details(c)
    return list(contacts.values()) + [dict(details(c), pending=True)
                                      for c in pending.values() if c["child"] == child]
