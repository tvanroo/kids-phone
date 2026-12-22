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
    for child, plan in state.get("textPlans", {}).items():
        allowed = approved(state, child)
        for rule in plan["rules"]:
            for direction in ("send", "receive"):
                audience = rule[direction]
                if audience != "all":
                    audience["numbers"] = [n for n in audience["numbers"] if n in allowed]
    for key, c in list(state.get("suggestions", {}).items()):
        if c["number"] in approved(state, c["child"]):
            del state["suggestions"][key]


# Calling regions supported by the bundled libphonenumber-js metadata.
REGIONS = frozenset("AC AD AE AF AG AI AL AM AO AR AS AT AU AW AX AZ BA BB BD BE BF BG BH BI BJ BL BM BN BO BQ BR BS BT BW BY BZ CA CC CD CF CG CH CI CK CL CM CN CO CR CU CV CW CX CY CZ DE DJ DK DM DO DZ EC EE EG EH ER ES ET FI FJ FK FM FO FR GA GB GD GE GF GG GH GI GL GM GN GP GQ GR GT GU GW GY HK HN HR HT HU ID IE IL IM IN IO IQ IR IS IT JE JM JO JP KE KG KH KI KM KN KP KR KW KY KZ LA LB LC LI LK LR LS LT LU LV LY MA MC MD ME MF MG MH MK ML MM MN MO MP MQ MR MS MT MU MV MW MX MY MZ NA NC NE NF NG NI NL NO NP NR NU NZ OM PA PE PF PG PH PK PL PM PR PS PT PW PY QA RE RO RS RU RW SA SB SC SD SE SG SH SI SJ SK SL SM SN SO SR SS ST SV SX SY SZ TA TC TD TG TH TJ TK TL TM TN TO TR TT TV TW TZ UA UG US UY UZ VA VC VE VG VI VN VU WF WS XK YE YT ZA ZM ZW".split())


def change(state, args):
    check(args.get("expectedRevision") == state["revision"])
    data = deepcopy(book(state))
    action = args["action"]
    if action == "country" or (action == "save" and "country" in args):
        country = args.get("country")
        check(isinstance(country, str) and country in REGIONS)
        check(action == "country" or "country" not in data)
        data["country"] = country
    if action == "country":
        state["directory"] = data
        return
    if action == "group":
        group = clean(args["name"], 32)
        check(group and group.casefold() not in {"all","family","parents"} and len(data["groups"]) < 32)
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


def sync(state, device, body, reply):
    """Child identity comes exclusively from the confirmed device record."""
    child = device["child"]
    token = body.get("contactSubmission")
    receipts = device.get("contactReceipts", [])
    allowed = approved(state, child)
    pending = state.get("suggestions", {})
    if "contactSubmission" in body and not (isinstance(token, str) and re.fullmatch("[0-9a-f]{32}", token)):
        pass  # Reject the draft only. Older agents omit the field altogether.
    elif "suggestContact" in body and token in receipts:
        # The parent may have declined or removed it since the lost response.
        reply["contactReceipt"] = token
    elif "suggestContact" in body:
        # Invalid drafts and a full queue must never interrupt policy sync.
        try:
            item = details(body["suggestContact"])
        except (KeyError, ValueError):
            item = None
        if (item and item["number"] not in allowed and not waiting(state, child, item["number"])
                and sum(c["child"] == child for c in pending.values()) < 20):
            pending[secrets.token_hex(16)] = dict(item, child=child)
            state["suggestions"] = pending
        if token and item and (item["number"] in allowed or waiting(state, child, item["number"])):
            # One outstanding draft per phone. Retain a bounded history for delayed retries.
            device["contactReceipts"] = (receipts + [token])[-32:]
            reply["contactReceipt"] = token
    contacts = {n: dict(number=n, name=n, address="") for n in sorted(allowed)}
    for c in book(state)["entries"]:
        if c["child"] in (None, child) and c["number"] in allowed:
            contacts[c["number"]] = details(c)
    return list(contacts.values()) + [dict(details(c), pending=True)
                                      for c in pending.values() if c["child"] == child]


def set_rules(state, args, zones, now):
    """Array order is priority. The last rule must be an unconditional fallback."""
    check(args.get("expectedRevision") == state["revision"])
    child = args["child"]
    saved = state.setdefault("textPlans", {})
    if "minutes" in args:
        plan = saved[child]
        minutes = args["minutes"]
        check(type(minutes) is int and 0 <= minutes <= 1440)
        if minutes:
            index = args["index"]
            check(type(index) is int and 0 <= index < len(plan["rules"]))
            plan["override"] = dict(index=index, until=now + minutes * 60)
        else:
            plan.pop("override", None)
        return
    rules = args["rules"]
    check(type(rules) is list and 1 <= len(rules) <= 12)
    seen = set()
    for i, r in enumerate(rules):
        check(type(r) is dict and set(r) == {"name", "days", "start", "end", "zone", "send", "receive"})
        name = clean(r["name"], 40)
        check(name and name == r["name"] and name.casefold() not in seen)
        seen.add(name.casefold())
        check(r["zone"] == "" or r["zone"] in zones)
        check(r["days"] in ("daily", "weekdays", "weekends", "1", "2", "3", "4", "5", "6", "7"))
        if r["start"] != "" or r["end"] != "":
            check(all(re.fullmatch(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]", r[k]) for k in ("start", "end")))
            check(r["start"] != r["end"])
        fallback = r["days"] == "daily" and r["zone"] == r["start"] == ""
        check(fallback == (i == len(rules)-1))
        for direction in ("send", "receive"):
            a = r[direction]
            if a == "all":
                continue
            check(type(a) is dict and set(a) == {"groups", "numbers"})
            for key, choices in (("groups", book(state)["groups"]), ("numbers", approved(state, child))):
                check(type(a[key]) is list and len(a[key]) <= len(choices))
                check(set(a[key]) <= set(choices))
    saved[child] = dict(rules=deepcopy(rules))


def restrict(state, child, policy):
    """Keep legacy clients closed. Only a rules-aware reader can consume the grants."""
    plan = deepcopy(state["textPlans"][child])
    plan["periods"] = policy.get("approvalPeriods", {})
    plan["members"] = {c["number"]: c["memberships"][child] for c in book(state)["entries"]
                       if c["child"] in (None, child) and child in c["memberships"]}
    policy.update(textPlan=plan, numbers=[], approvalPeriods={})
