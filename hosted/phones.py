"""Android transport adapter. Only the isolated TLS harness enables enrollment."""
from contextlib import closing
import json
import secrets
import sqlite3

from custom_components.kids_phone.policy import Household, digest, require


def routes(con):
    con.execute("CREATE TABLE IF NOT EXISTS routes (kind TEXT, id TEXT, tenant TEXT, PRIMARY KEY(kind,id))")


def update_routes(con, tenant, state):
    routes(con)
    con.execute("DELETE FROM routes WHERE tenant=?", (tenant,))
    for kind, items in (("ticket", state.get("tickets",{})), ("device",state["home"]["devices"])):
        con.executemany("INSERT INTO routes VALUES(?,?,?)", ((kind,k,tenant) for k in items))


def manage(con, tenant, state, data, hosts):
    import segno
    engine = Household(state["home"])
    engine.tickets = state.get("tickets",{})
    op = data["op"]
    if op == "pair":
        require(hosts)
        raw = engine.admin("owner",op,dict(child=data["child"],hosts=hosts))
        result = {"child":data["child"],"qr":segno.make(json.dumps(raw,separators=(",",":"))).png_data_uri(scale=5)}
    elif op == "confirm":
        result = engine.admin("owner",op,dict(device=data["device"],confirmation=data["confirmation"]))
    else:
        require(op == "revoke")
        result = engine.admin("owner",op,dict(device=data["device"]))
    state["tickets"] = engine.tickets
    update_routes(con, tenant, state)
    return result


def sync(db, device, proof, body, now):
    from .service import active
    require(type(body) is dict and type(device) is str and type(proof) is str)
    lookup = ("ticket",digest(body["ticket"])) if "ticket" in body else ("device",device)
    with closing(sqlite3.connect(db,isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        routes(con)
        row = con.execute("SELECT tenant,state FROM routes JOIN homes USING(tenant) WHERE kind=? AND id=?",
                          lookup).fetchone()
        require(row)
        tenant, state = row[0], json.loads(row[1])
        require(active(state["plan"],now))
        engine = Household(state["home"])
        engine.tickets = state.get("tickets",{})
        def stamp():
            record = state["home"]["devices"][device]
            child = record["child"]
            pending = sorted(k for k,v in state["home"].get("suggestions",{}).items() if v["child"]==child)
            return digest(json.dumps([record["keyHash"],child,state["home"]["revision"],pending]))

        if "contactWait" in body:
            record = state["home"]["devices"][device]
            require(set(body)=={"contactWait"} and type(body["contactWait"]) is str
                    and len(body["contactWait"])==64 and record["confirmed"]
                    and not record.get("rollbackDetected")
                    and secrets.compare_digest(digest(proof),record["keyHash"]))
            return {"changed":body["contactWait"] != stamp()}
        reply = engine.phone(device, proof, body)
        if "policy" in reply and "studio" in state["home"]:
            from .studio import compile_child
            home=state["home"]
            record=home["devices"][device]
            plan=compile_child(home,record["child"])
            reply["studio"]=plan
            if plan:
                from .studio import CATALOG
                allowed={pkg for kind in ("required","optional","background")
                         for packages in plan["policies"][kind].values() for pkg in packages}
                names={pkg:CATALOG[pkg] for pkg in allowed if pkg in CATALOG}
                if allowed-names.keys() and con.execute(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='public_apps'").fetchone():
                    names.update((pkg,title) for pkg,title in con.execute("SELECT package,title FROM public_apps")
                                 if pkg in allowed)
                plan["appNames"]=names
            status=body.get("studioStatus")
            if plan and isinstance(status,dict) and status.get("revision")==home["revision"]:
                periods={"Everyday",*(p["name"] for p in plan["periods"])}
                background={pkg for packages in plan["policies"]["background"].values() for pkg in packages}
                apps=status.get("apps")
                if isinstance(status.get("period"),str) and status["period"] in periods and isinstance(apps,dict) and len(apps)<=40:
                    record["studioStatus"]=dict(revision=home["revision"],period=status["period"],
                        apps={k:v for k,v in apps.items() if k in allowed and
                              (v in ("installed","paused","missing","requested","available") or
                               (k in background and v in ("locationDenied","locationLimited","locationGranted")))})
        if "addressBook" in reply:
            reply["contactStamp"] = stamp()
        if lookup[0] == "ticket":
            state["tickets"] = engine.tickets
            update_routes(con,tenant,state)
        con.execute("UPDATE homes SET state=? WHERE tenant=?", (json.dumps(state),tenant))
        con.commit()
        return reply


def summary(home, now):
    result = {}
    for device, record in home["devices"].items():
        if not record["confirmed"] and record["expires"] <= now:
            continue
        report = record.get("status",{})
        if not record["confirmed"]:
            label = "Awaiting code"
        elif not 0 <= now - record.get("last",0) < 900:
            label = "Waiting for a recent report"
        elif report.get("revision") != home["revision"]:
            label = "Settings pending"
        elif report.get("parent") is True:
            label = "Parent mode"
        elif report.get("owner") is False:
            label = "Ordinary install · kids can leave the launcher"
        elif (all(report.get(k) is True for k in ("owner","managed","home","kiosk","activityGuard","systemGuard"))
              and report.get("parent") is False and report.get("lockInterrupted") is False):
            label = "Phone reported a locked kiosk"
        else:
            label = "Kiosk safeguards unconfirmed"
        result[device] = dict(child=record["child"],confirmed=record["confirmed"],status=label)
        if record["confirmed"] and record["child"] in home.get("studio",{}).get("assignments",{}):
            studio=record.get("studioStatus",{})
            if studio.get("revision")==home["revision"]:
                result[device]["studioStatus"]=studio
            else:
                result[device]["status"]+=" · Schedule unconfirmed. Check Agent version and sync."
    return result
