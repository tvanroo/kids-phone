"""Small invitation lab behind Front Door. Only synthetic families, no live payments."""
import asyncio
import base64
from collections import Counter
from contextlib import contextmanager
import hashlib
import ipaddress
import json
import logging
import os
from pathlib import Path
import sqlite3
import tempfile
import time
import zlib

from aiohttp import web

from .identity import dispatch, initialize
from .phones import sync

ROOT = Path(__file__).parent
PREFIX = "/kids-phone/"
SYNC = "/api/kids_phone/sync"
HEADERS = {
    "Cache-Control":"private, no-store",
    "Content-Security-Policy":"default-src 'self'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'; form-action 'none'; object-src 'none'",
    "X-Content-Type-Options":"nosniff",
    "Referrer-Policy":"no-referrer",
}


class Checkpoint:
    """One bounded lab database with optimistic concurrency. A stale writer must fail closed."""
    def __init__(self, container):
        self.container = container

    def load(self):
        from azure.cosmos.exceptions import CosmosResourceNotFoundError
        try:
            return self.container.read_item(item="lab",partition_key="lab")
        except CosmosResourceNotFoundError:
            return None

    def save(self, previous, raw):
        from azure.core import MatchConditions
        payload = base64.b64encode(zlib.compress(raw)).decode()
        if len(payload)>1500000:
            raise ValueError("Lab full")
        item = dict(id="lab",data=payload)
        if previous:
            self.container.replace_item(item="lab",body=item,etag=previous["_etag"],
                                        match_condition=MatchConditions.IfNotModified)
        else:
            self.container.create_item(item)


@contextmanager
def database(store):
    with tempfile.TemporaryDirectory() as temp:
        path = Path(temp)/"lab.sqlite"
        prior = store.load()
        before = zlib.decompress(base64.b64decode(prior["data"])) if prior else None
        if before:
            path.write_bytes(before)
        else:
            initialize(path)
        try:
            yield path
        finally:
            after = path.read_bytes()
            if after != before:
                store.save(prior,after)


def application(store, origin, front, networks):
    if not origin.startswith("https://") or not front or not networks:
        raise ValueError("Missing staging perimeter")
    lock = asyncio.Lock()
    counts = Counter()
    minute = 0

    def process(op, cookie, data, device, proof):
        with database(store) as db:
            now = int(time.time())
            if op == SYNC:
                return sync(db,device,proof,data,now),None
            return dispatch(db,cookie,data,now,[origin])

    async def handle(request):
        nonlocal minute
        path = request.path
        if path == "/health/ready":
            return web.Response(text="ready",headers=HEADERS)
        if request.headers.getall("X-Azure-FDID",[]) != [front]:
            raise web.HTTPForbidden()
        try:
            address, = request.headers.getall("X-Azure-SocketIP",[])
            client = str(ipaddress.ip_address(address))
        except ValueError:
            raise web.HTTPForbidden()
        source = hashlib.sha256(client.encode()).hexdigest()
        if path != SYNC and source not in networks:
            raise web.HTTPForbidden()
        stamp = int(time.monotonic()//60)
        if stamp != minute:
            minute=stamp
            counts.clear()
        counts[source]+=1
        if counts[source]>180 or len(counts)>512:
            raise web.HTTPTooManyRequests()
        if request.method=="GET":
            files = {"":("index.html","text/html"),"phone.js":("phone.js","text/javascript"),"studio.js":("studio.js","text/javascript"),"app.js":("app.js","text/javascript"),"style.css":("style.css","text/css")}
            if not path.startswith(PREFIX) or path[len(PREFIX):] not in files:
                raise web.HTTPNotFound()
            name,mime = files[path[len(PREFIX):]]
            return web.Response(body=(ROOT/name).read_bytes(),content_type=mime,charset="utf-8",headers=HEADERS)
        if request.method!="POST" or path not in (PREFIX+"api",SYNC):
            raise web.HTTPNotFound()
        if path!=SYNC and (request.headers.get("Origin")!=origin or request.content_type!="application/json"):
            raise web.HTTPForbidden()
        if path==SYNC and (not request.content_length or request.content_length>16384):
            raise web.HTTPRequestEntityTooLarge(max_size=16384,actual_size=request.content_length or 0)
        try:
            data = json.loads(await request.read())
            if type(data) is not dict or (path!=SYNC and data.get("op")=="tick"):
                raise ValueError
            if data.get("op") in ("register","recover","login","join","parentAccess"):
                counts[(source,"account")]+=1
                if counts[(source,"account")]>15:
                    raise web.HTTPTooManyRequests()
            if path!=SYNC and data.get("op")=="listing":
                counts[(source,"listing")]+=1
                if counts[(source,"listing")]>6:
                    raise web.HTTPTooManyRequests()
            async def execute():
                async with lock:
                    return await asyncio.to_thread(process,path,request.cookies.get("kp_stage",""),data,
                        request.headers.get("X-Device"),request.headers.get("X-Device-Proof"))
            result,key = await execute()
            if path==SYNC and result=={"changed":False}:
                # Sleep outside the write lock. Never deliver policy via the wait endpoint.
                await asyncio.sleep(4)
                result,key = await execute()
        except (TypeError,AttributeError,KeyError,ValueError,RecursionError,PermissionError,sqlite3.IntegrityError):
            raise web.HTTPForbidden() if path==SYNC else web.HTTPBadRequest()
        except web.HTTPException:
            raise
        except Exception as exc:
            logging.error("Staging transaction unavailable (%s)",type(exc).__name__)
            raise web.HTTPServiceUnavailable()
        reply = web.json_response(result,headers=HEADERS)
        if key is not None:
            reply.set_cookie("kp_stage",key,path=PREFIX,secure=True,httponly=True,samesite="Strict")
        return reply

    app = web.Application(client_max_size=1500000)
    app.router.add_route("*","/{path:.*}",handle)
    return app


def main():
    from azure.cosmos import CosmosClient
    from azure.identity import ManagedIdentityCredential
    env = os.environ
    client = CosmosClient(env["DATABASE_ENDPOINT"],credential=ManagedIdentityCredential(client_id=env["CLIENT_ID"]))
    collection = client.get_database_client("kids-phone-stage").get_container_client("checkpoints")
    store = Checkpoint(collection)
    with database(store):
        pass
    app = application(store,env["STAGE_ORIGIN"],env["FRONT_ID"],set(env["ADMIN_NETS"].split(",")))
    web.run_app(app,host="0.0.0.0",port=8080,access_log=None)


if __name__=="__main__":
    main()
