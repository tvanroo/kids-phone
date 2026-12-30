"""Linked family contacts in the hosted household transaction."""
import re
import secrets

from custom_components.kids_phone import directory
from custom_components.kids_phone.policy import Household, label, require
from . import locations, phones

_STREET_SUFFIXES = {
    "street": "St", "avenue": "Ave", "road": "Rd", "drive": "Dr",
    "boulevard": "Blvd", "lane": "Ln", "court": "Ct", "place": "Pl",
    "parkway": "Pkwy",
}
_DIRECTIONALS = {
    "north": "N", "south": "S", "east": "E", "west": "W",
    "northeast": "NE", "northwest": "NW", "southeast": "SE", "southwest": "SW",
}
_US_STATES = {
    "alabama": "AL", "alaska": "AK", "arizona": "AZ", "arkansas": "AR",
    "california": "CA", "colorado": "CO", "connecticut": "CT", "delaware": "DE",
    "district of columbia": "DC", "florida": "FL", "georgia": "GA", "hawaii": "HI",
    "idaho": "ID", "illinois": "IL", "indiana": "IN", "iowa": "IA",
    "kansas": "KS", "kentucky": "KY", "louisiana": "LA", "maine": "ME",
    "maryland": "MD", "massachusetts": "MA", "michigan": "MI", "minnesota": "MN",
    "mississippi": "MS", "missouri": "MO", "montana": "MT", "nebraska": "NE",
    "nevada": "NV", "new hampshire": "NH", "new jersey": "NJ", "new mexico": "NM",
    "new york": "NY", "north carolina": "NC", "north dakota": "ND", "ohio": "OH",
    "oklahoma": "OK", "oregon": "OR", "pennsylvania": "PA", "rhode island": "RI",
    "south carolina": "SC", "south dakota": "SD", "tennessee": "TN", "texas": "TX",
    "utah": "UT", "vermont": "VT", "virginia": "VA", "washington": "WA",
    "west virginia": "WV", "wisconsin": "WI", "wyoming": "WY",
}
_SUFFIX_RE = re.compile(r"\b(" + "|".join(_STREET_SUFFIXES) + r")\b\.?", re.IGNORECASE)
_UNIT_RE = re.compile(r"\b(apartment|suite)\b\.?", re.IGNORECASE)
_POST_NUM_DIR_RE = re.compile(
    r"^(\s*\d+[A-Za-z]?(?:-\d+)?\s+)(" + "|".join(_DIRECTIONALS) + r")\b\.?",
    re.IGNORECASE,
)
_POST_SUFFIX_DIR_RE = re.compile(
    r"(\b(?:St|Ave|Rd|Dr|Blvd|Ln|Ct|Pl|Pkwy|Way|Ter|Cir)\.?\s+)(" + "|".join(_DIRECTIONALS) + r")\b\.?(?=\s|$)",
    re.IGNORECASE,
)
_STATE_NAME_ZIP_RE = re.compile(
    r"(,\s*|\s+)(" + "|".join(sorted(_US_STATES, key=len, reverse=True)) + r")(\s+\d{5}(?:-\d{4})?)$",
    re.IGNORECASE,
)
_STATE_CODE_ZIP_RE = re.compile(r"(,\s*|\s+)([a-z]{2})(\s+\d{5}(?:-\d{4})?)$", re.IGNORECASE)
_CA_POSTAL_RE = re.compile(r"\b([A-Za-z]\d[A-Za-z])[\s-]?(\d[A-Za-z]\d)\b")


def normalize_address(raw):
    """Normalize common US/CA address formatting while preserving international strings."""
    text = " ".join((raw or "").split())
    if not text:
        return ""
    parts = [p.strip() for p in text.split(",")]
    street = _SUFFIX_RE.sub(lambda m: _STREET_SUFFIXES[m.group(1).lower()], parts[0])
    street = _POST_NUM_DIR_RE.sub(lambda m: m.group(1) + _DIRECTIONALS[m.group(2).lower()], street)
    street = _POST_SUFFIX_DIR_RE.sub(lambda m: m.group(1) + _DIRECTIONALS[m.group(2).lower()], street)
    parts[0] = street
    text = ", ".join(parts)
    text = _UNIT_RE.sub(lambda m: "Apt" if m.group(1).lower() == "apartment" else "Ste", text)
    text = _STATE_NAME_ZIP_RE.sub(lambda m: m.group(1) + _US_STATES[m.group(2).lower()] + m.group(3), text)
    text = _STATE_CODE_ZIP_RE.sub(lambda m: m.group(1) + m.group(2).upper() + m.group(3), text)
    text = _CA_POSTAL_RE.sub(lambda m: (m.group(1) + " " + m.group(2)).upper(), text)
    return text


def roster(home, parents):
    people = {"child:"+name: name for name in home["children"]}
    people.update({"parent:"+name: name for name in parents})
    people.update({key:card["name"] for key,card in home.get("cards", {}).items()
                   if key.startswith(("saved:", "parent:"))})
    return {key: home.get("cards", {}).get(key, dict(name=name, number="", email="", address=""))
            for key, name in people.items()}


def _normalize_contact_number(raw: str, country: str = "") -> str:
    s = raw.strip()
    if not s:
        return ""
    if re.search(r"[A-Za-z]", s):
        return s
    if s.startswith("+"):
        digits = re.sub(r"[\s().-]+", "", s[1:])
        return "+" + digits
    if re.fullmatch(r"[\d\s().-]+", s):
        digits = re.sub(r"\D", "", s)
        cc = (country or "US").upper()
        if cc in ("US", "CA"):
            if len(digits) == 10 and digits[0] in "23456789":
                return "+1" + digits
            if len(digits) == 11 and digits[0] == "1" and digits[1] in "23456789":
                return "+" + digits
    return s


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
        name = " ".join(directory.clean(data["name"], 64).split())
        raw_email = directory.clean(data.get("email", ""), 254).strip()
        email = (raw_email.rsplit("@", 1)[0] + "@" + raw_email.rsplit("@", 1)[1].lower()) if "@" in raw_email else raw_email
        require(name and (not email or re.fullmatch(r"[^@\s]+@[^@\s]+\.[^@\s]+", email)))
        address = normalize_address(directory.clean(data.get("address", ""), 160))
        country = home.get("directory", {}).get("country") or ""
        norm_number = _normalize_contact_number(directory.clean(data.get("number", ""), 32), country)
        card = dict(name=name, email=email, address=address, number=norm_number)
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
        for field in ("children", "approvalPeriods", "rewardRules", "textPlans", "weeklyPolicies", "playStoreModes", "schoolZones"):
            move(home.get(field, {}), old, name)
        locations.rename_or_delete_child(con, tenant, old, None if deleting else name)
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


def change_contact(home, data):
    """Edit an ordinary approval without changing any linked account card."""
    entries = directory.book(home)["entries"]
    entry = next((e for e in entries if e["id"] == data["id"]), None)
    require(entry and all(card.get("id") != entry["id"] for card in home.get("cards", {}).values()))
    removing = data["op"] == "removeContact"
    source = entry["child"]
    target = source if removing else data["scope"]
    require(target is None or target in home["children"])
    require(source is None or target in (source, None))
    engine = Household(home)
    if not home["children"]:
        # Family contacts outlive the last child. There is no child to bind a
        # directory edit to, so update the family number list and prune as usual.
        require(source is None)
        numbers = list(home["family"])
        numbers.remove(entry["number"])
        if not removing:
            fields = directory.details(data)
            require(fields["number"] not in numbers)
            entry.update(fields)
            numbers.append(fields["number"])
        engine.admin("owner", "family", dict(numbers=sorted(numbers)))
        return
    child = source or target or next(iter(home["children"]))
    args = dict(id=entry["id"], child=child, expectedRevision=home["revision"], action="remove")
    if not removing:
        fields = directory.details(data)
        # Never transfer trusted groups to a replacement number.
        groups = entry["memberships"].get(child, []) if fields["number"] == entry["number"] else []
        args.update(fields, action="save", family=target is None, groups=groups)
    engine.admin("owner", "directory", args)
