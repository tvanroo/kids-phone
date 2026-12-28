"""Reusable family policies. A phone receives only its own resolved alternatives."""
from copy import deepcopy
import re
import secrets

from .policy import SAFE_BASELINE_APPS, require, valid_app_package, refresh_approval_periods
from .directory import clean, book

APPS = ("required", "background", "optional")
TYPES = ("contacts", "messages", *APPS, "calendars", "settings")
CONTROLS = ("brightness","volume","theme","timeout","wallpaper","bluetooth","wifi","ringtone","alarm","flashlight")
BASIC = ["brightness","volume","theme","bluetooth","alarm","flashlight"]
CATALOG = {
    "com.google.android.dialer":"Phone (Google)",
    "com.samsung.android.dialer":"Phone (Samsung)",
    "com.google.android.apps.messaging":"Google Messages",
    "com.samsung.android.messaging":"Samsung Messages",
    "com.google.android.deskclock":"Clock (Google)",
    "com.sec.android.app.clockpackage":"Clock (Samsung)",
    "com.google.android.calculator":"Calculator (Google)",
    "com.sec.android.app.popupcalculator":"Calculator (Samsung)",
    "com.google.android.contacts":"Google Contacts",
    "com.samsung.android.app.contacts":"Samsung Contacts",
    "com.google.android.calendar":"Google Calendar",
    "com.samsung.android.calendar":"Samsung Calendar",
    "com.google.android.GoogleCamera":"Camera (Google)",
    "com.sec.android.app.camera":"Camera (Samsung)",
    "com.google.android.apps.photos":"Google Photos",
    "com.sec.android.gallery3d":"Samsung Gallery",
    "com.android.chrome":"Chrome",
    "com.sec.android.app.sbrowser":"Samsung Internet",
    "com.google.android.gm":"Gmail",
    "com.apple.android.music":"Apple Music",
    "io.homeassistant.companion.android":"Home Assistant",
    "com.spotify.music":"Spotify",
    "org.khanacademy.android":"Khan Academy",
    "com.google.android.apps.maps":"Google Maps",
    "com.google.android.apps.classroom":"Google Classroom",
    "com.google.android.keep":"Google Keep",
}
CLOCK = re.compile(r"(?:[01][0-9]|2[0-3]):[0-5][0-9]")


def defaults():
    policies = {
        "contacts":[("All approved",["all"]),("Family",["family"]),("Parents",["parents"])],
        "messages":[("Send and receive","approved"),("Receive only","receive"),("Off","off")],
        "required":[
            ("Essentials",list(SAFE_BASELINE_APPS.keys())),
            ("School kit",[
                "com.google.android.apps.classroom",
                "org.khanacademy.android",
                "com.google.android.calculator",
                "com.sec.android.app.popupcalculator",
                "com.google.android.deskclock",
                "com.sec.android.app.clockpackage",
                "com.google.android.calendar",
                "com.samsung.android.calendar",
            ]),
        ],
        "background":[("No background apps",[]),("Family safety",["io.homeassistant.companion.android"])],
        "optional":[
            ("No extras",[]),
            ("Music",["com.apple.android.music"]),
            ("Spotify & Audio",["com.spotify.music","com.apple.android.music"]),
            ("Learning & Reading",["org.khanacademy.android","com.google.android.apps.classroom","com.google.android.keep"]),
            ("Browser & Maps",["com.android.chrome","com.sec.android.app.sbrowser","com.google.android.apps.maps"]),
        ],
        "calendars":[("Hidden",{}),("Family agenda",{"Family":["read",True]})],
        "settings":[("Basic",BASIC),("Independent",list(CONTROLS)),("Locked",[])],
    }
    return dict(policies={k:{str(i):dict(name=n,value=v) for i,(n,v) in enumerate(rows)}
                          for k,rows in policies.items()}, periods={}, assignments={})


def valid_name(s):
    require(type(s) is str and s == clean(s,64) and s and not s.startswith("_"))


def validate(studio, home):
    require(set(studio)=={"policies","periods","assignments"})
    policies, periods = studio["policies"],studio["periods"]
    require(type(policies) is dict and set(policies)==set(TYPES))
    for kind, entries in policies.items():
        require(type(entries) is dict and 1<=len(entries)<=64)
        names=set()
        for key, item in entries.items():
            require(re.fullmatch("[a-f0-9]{1,32}",key) and set(item)=={"name","value"})
            valid_name(item["name"])
            require(item["name"].casefold() not in names)
            names.add(item["name"].casefold())
            val=item["value"]
            if kind=="messages":
                require(val in ("approved","receive","off"))
            elif kind=="calendars":
                require(type(val) is dict and len(val)<=32)
                for name, rule in val.items():
                    valid_name(name)
                    require(type(rule) is list and len(rule)==2 and rule[0] in ("read","write")
                            and type(rule[1]) is bool)
            else:
                require(type(val) is list and len(val)<=100 and all(type(i) is str for i in val)
                        and len(set(val))==len(val))
                if kind in APPS:
                    require(all(valid_app_package(pkg) for pkg in val))
                elif kind=="settings":
                    require(set(val)<=set(CONTROLS))
                else:
                    require(set(val)<={"all","family","parents",*book(home)["groups"]})
    require(type(periods) is dict and len(periods)<=16)
    names=set()
    for key,p in periods.items():
        require(re.fullmatch("[a-f0-9]{16}",key) and set(p)=={"name","days","start","end","priority"})
        valid_name(p["name"])
        require(p["name"].casefold() not in names|{"everyday"})
        names.add(p["name"].casefold())
        require(type(p["days"]) is list and 1<=len(p["days"])<=7 and
                all(type(i) is int and 1<=i<=7 for i in p["days"]) and len(set(p["days"]))==len(p["days"]))
        require(CLOCK.fullmatch(p["start"]) and CLOCK.fullmatch(p["end"]) and p["start"]!=p["end"])
        require(type(p["priority"]) is int and 1<=p["priority"]<=999)
    require(len({p["priority"] for p in periods.values()})==len(periods))
    assignments=studio["assignments"]
    require(type(assignments) is dict and assignments.keys()<=home["children"].keys())
    for rows in assignments.values():
        require(type(rows) is dict and rows.keys()<=set(periods)|{"everyday"})
        for selection in rows.values():
            require(type(selection) is dict and selection.keys()<=set(TYPES))
            for kind,key in selection.items():
                require(type(key) is str and key in policies[kind])


def _everyday_off(studio):
    policies=studio["policies"]["messages"]
    return {child for child,rows in studio["assignments"].items()
            if (key:=rows.get("everyday",{}).get("messages")) is not None
            and policies[key]["value"]=="off"}


def change(home,data):
    studio=deepcopy(home.get("studio") or defaults())
    previous_off=_everyday_off(studio)
    op=data["op"]
    if op=="assign":
        child=data["child"]
        require(child in home["children"])
        studio["assignments"][child]=data["rows"]
    elif op=="groups":
        rows=book(home)["entries"]
        entry=next((e for e in rows if e["id"]==data["id"]),None)
        child=data["child"]
        require(child in home["children"] and entry and entry["child"] in (None,child))
        groups=data["groups"]
        require(type(groups) is list and len(groups)<=32 and set(groups)<=set(book(home)["groups"]))
        entry["memberships"][child]=sorted(set(groups))
    else:
        require(op in ("period","policy"))
        entries=studio["periods"] if op=="period" else studio["policies"][data["kind"]]
        key=data.get("id")
        if key is not None:
            require(key in entries)
        else:
            key=secrets.token_hex(8)
        if data.get("remove") is True:
            del entries[key]
            if op=="period":
                for rows in studio["assignments"].values():
                    rows.pop(key,None)
        else:
            entries[key]=data["item"]
    validate(studio,home)
    home["studio"]=studio
    home["revision"]+=1
    # A phone may reconnect only after Off was already lifted. End both the
    # earlier grant and any grants used by scheduled exceptions during Off.
    for child in previous_off ^ _everyday_off(studio):
        home.get("approvalPeriods",{}).pop(child,None)
    refresh_approval_periods(home)


def matches(period, day, clock):
    start,end=period["start"],period["end"]
    if start<end:
        return day in period["days"] and start<=clock<end
    return (day in period["days"] and clock>=start or
            (day-2)%7+1 in period["days"] and clock<end)


def active(rows,day,clock):
    return next((row for row in rows if matches(row,day,clock)),None)


def compile_child(home,child,*,parent_group=True):
    studio=home.get("studio")
    if not studio or child not in studio["assignments"]:
        return None
    assignments=studio["assignments"][child]
    periods=[]
    for key,p in sorted(studio["periods"].items(),key=lambda kv:-kv[1]["priority"]):
        if key in assignments:
            periods.append(dict(p,id=key))
    used={k:{} for k in TYPES}
    for row in assignments.values():
        for kind,key in row.items():
            used[kind][key]=studio["policies"][kind][key]["value"]
    tags={}
    if used["contacts"]:
        family=set(home.get("family",()))
        allowed=family | set(home["children"][child].get("numbers",()))
        parents={card["number"] for k,card in home.get("cards",{}).items() if k.startswith("parent:")}
        for number in sorted(allowed):
            tags[number]=(["family"] if number in family else [])+(["parents"] if number in parents else [])
        for entry in book(home)["entries"]:
            number=entry["number"]
            if entry["child"] in (None,child) and number in tags:
                groups=entry["memberships"].get(child,[])
                # Group names are parent input. Never turn a local group into a built-in audience.
                tags[number].extend(g for g in groups if g not in ("all","family","parents"))
                if parent_group and "Parents" in groups and "parents" not in tags[number]:
                    tags[number].append("parents")
    names={pkg:CATALOG[pkg] for pkg in assigned_apps(used) if pkg in CATALOG}
    return dict(version=1,periods=periods,rows=assignments,policies=used,tags=tags,appNames=names)


def assigned_apps(policies):
    return {pkg for kind in APPS for packages in policies[kind].values() for pkg in packages}


def recent_report(record, now):
    # Other messages can refresh the device heartbeat without an app observation.
    if 0 <= now - record.get("studioObserved", -900) < 900:
        return record.get("studioStatus", {})
    return {}


def accept_status(plan, record, status, revision, now):
    """Store only current, assigned app reports. Treat phone assertions as advisory."""
    if not plan or not isinstance(status,dict) or type(status.get("revision")) is not int or status["revision"]!=revision:
        return
    periods={"Everyday",*(p["name"] for p in plan["periods"])}
    apps=status.get("apps")
    if (not isinstance(status.get("period"),str) or status["period"] not in periods
            or not isinstance(apps,dict) or len(apps)>40):
        return
    allowed=assigned_apps(plan["policies"])
    background={pkg for packages in plan["policies"]["background"].values() for pkg in packages}
    record["studioStatus"]=dict(revision=revision,period=status["period"],
        apps={k:v for k,v in apps.items() if k in allowed and
              (v in ("installed","paused","missing","requested","available") or
               (k in background and v in ("locationDenied","locationLimited","locationGranted")))})
    record["studioObserved"]=now
    checks=status.get("checks")
    if not isinstance(checks,dict) or len(checks)>40:
        return
    required={pkg for packages in plan["policies"]["required"].values() for pkg in packages}
    observed={}
    for pkg,value in record["studioStatus"]["apps"].items():
        if value not in ("installed","paused","locationDenied","locationLimited","locationGranted"):
            continue
        codes={"limited","parent","unknown","suspended"}
        if value=="paused":
            codes.add("notSuspended")
        elif pkg in required or pkg in background:
            codes.update(("removalBlocked","removalOpen"))
            if pkg in background:
                codes.update(("both","controlOnly","controlMissing"))
        else:
            continue
        code=checks.get(pkg)
        if isinstance(code,str) and code in codes:
            observed[pkg]=code
    if observed:
        record["studioStatus"]["checks"]=observed
