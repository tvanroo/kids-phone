import base64
from pathlib import Path
import hashlib
import secrets
import zlib

import pytest
from aiohttp.test_utils import TestClient, TestServer

from hosted.cloud import application, PREFIX, SYNC


class Store:
    state = None

    def load(self):
        return self.state

    def save(self, previous, raw):
        assert previous is self.state
        self.state = {"data":base64.b64encode(zlib.compress(raw))}


@pytest.mark.asyncio
async def test_cloud():
    store = Store()
    origin = "https://example.org"
    addr = "203.0.113.4"
    client = {"X-Azure-FDID":"demo","X-Azure-SocketIP":addr,"Origin":origin}
    other = dict(client, **{"X-Azure-SocketIP":"203.0.113.5"})
    def make():
        return TestClient(TestServer(application(store,origin,"demo",{hashlib.sha256(addr.encode()).hexdigest()})))
    async with make() as api:
        assert (await api.get(PREFIX)).status==403
        assert (await api.get(PREFIX,headers=other)).status==403
        assert (await api.get(PREFIX,headers=client)).status==200
        assert (await api.get(PREFIX+"phone.js",headers=other)).status==403
        library=await api.get(PREFIX+"phone.js",headers=client)
        panel=(Path(__file__).resolve().parents[1]/"custom_components/kids_phone/panel.js").read_text()
        assert library.content_type=="text/javascript"
        assert await library.text()==panel[panel.index("/* libphonenumber-js"):]
        assert (await api.post(SYNC,headers=other,json={})).status==403
        assert (await api.post(PREFIX+"api",headers=client,json={"op":"tick"})).status==400
        response = await api.post(PREFIX+"api",headers=client,json={"op":"register","name":"sample",
                                                                   "phrase":secrets.token_urlsafe(24)})
        assert response.status==200
        cookie = response.cookies["kp_stage"]
        assert cookie["secure"] and cookie["httponly"] and cookie["path"]==PREFIX
        client["Cookie"]="kp_stage="+cookie.value
    async with make() as api:
        state = await (await api.post(PREFIX+"api",headers=client,json={"op":"read"})).json()
        assert state["user"]=="sample" and state["enrollment"]
        assert (await api.post(PREFIX+"api",headers={**client,"Origin":"https://example.net"},
                               json={"op":"read"})).status==403
