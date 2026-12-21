"""Read-only staging connector. Scope is limited to aggregate sync health."""
from contextlib import closing
import json
import secrets
import sqlite3

from .identity import digest
from .service import active, DAY
from custom_components.kids_phone.policy import require


def prepare(con):
    con.execute("CREATE TABLE IF NOT EXISTS links (tenant TEXT PRIMARY KEY, code BLOB UNIQUE,"
                " stage TEXT, expires INTEGER)")


def link(con, tenant, op, now):
    prepare(con)
    code = None
    if op in ("link","unlink"):
        con.execute("DELETE FROM links WHERE tenant=?",(tenant,))
        if op == "link":
            code = secrets.token_urlsafe(32)
            con.execute("INSERT INTO links VALUES(?,?,?,?)",(tenant,digest(code),"pending",now+300))
    row = con.execute("SELECT stage FROM links WHERE tenant=? AND expires>?",(tenant,now)).fetchone()
    return {"linkStatus":row[0] if row else "off","linkCode":code}


def exchange(db, code, now):
    """One use per proof. The next proof is delivered only over the authenticated connection."""
    with closing(sqlite3.connect(db,isolation_level=None)) as con:
        con.execute("BEGIN IMMEDIATE")
        prepare(con)
        row = con.execute("SELECT tenant,expires,stage,state FROM links JOIN homes USING(tenant)"
                          " WHERE code=? AND expires>?",(digest(code),now)).fetchone()
        require(row)
        tenant, expires, stage, raw = row
        state = json.loads(raw)
        require(active(state["plan"],now))
        home = state["home"]
        devices = [d for d in home["devices"].values() if d["confirmed"]]
        next_code = secrets.token_urlsafe(32)
        con.execute("UPDATE links SET stage='linked',code=?,expires=? WHERE tenant=?",
                    (digest(next_code),now+30*DAY if stage=="pending" else expires,tenant))
        con.commit()
        return dict(nextCode=next_code,paired=len(devices),
                    current=sum(0 <= now-d.get("last",0) < 900 and
                                d.get("status",{}).get("revision")==home["revision"] for d in devices),
                    requests=len(home.get("suggestions",{})))


async def refresh(hass, client, origin, code):
    """Loopback test adapter. Keep credentials out of HA states, URLs and events."""
    require(origin.startswith("https://127.0.0.1:") and origin.rsplit(":",1)[1].isdigit())
    entity = "sensor.kids_phone_hosted_requests"
    try:
        async with client.post(origin+"/bridge",headers={"Authorization":"Bearer "+code},
                               allow_redirects=False,timeout=10) as response:
            require(response.status==200)
            data = await response.json()
            require(all(type(data[k]) is int and data[k]>=0 for k in ("paired","current","requests")))
            hass.states.async_set(entity,data["requests"],{k:data[k] for k in ("paired","current")})
            return data["nextCode"]
    except Exception:
        hass.states.async_set(entity,"unavailable")
        raise
