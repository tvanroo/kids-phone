import json
import secrets
import time
from unittest.mock import patch

import pytest

from hosted.identity import dispatch, initialize
from hosted.phones import sync


def test_phone_lifecycle(tmp_path):
    db = tmp_path/"phones.sqlite"
    initialize(db)
    now = int(time.time())
    homes = []
    for index in range(2):
        state, key = dispatch(db,"",dict(op="register",name="demo"+str(index),
                                        phrase=secrets.token_urlsafe(24)),now)
        def admin(op,**fields):
            return dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],
                                       **fields),int(time.time()),["https://example.org"])[0]

        state = admin("child",name="Demo",profile="Young Kids")
        with patch("segno.make") as encode:
            admin("pair",child="Demo")
            ticket = json.loads(encode.call_args.args[0])["ticket"]
        device, proof = secrets.token_hex(16), secrets.token_hex(32)
        pending = sync(db,device,proof,dict(ticket=ticket),now)
        with pytest.raises(ValueError):
            sync(db,secrets.token_hex(16),proof,dict(ticket=ticket),now)
        assert sync(db,device,proof,{},now) == {"pending":True}
        assert admin("confirm",device=device,confirmation="invalid")["action"]["remaining"] == 2
        state = admin("confirm",device=device,confirmation=pending["confirmation"])
        assert state["action"]["ok"]
        assert set(state["phones"]) == {device}
        assert proof not in json.dumps(state)
        homes.append((device,proof))
    first, second = homes
    with pytest.raises(ValueError):
        sync(db,first[0],second[1],{},now)
    with pytest.raises(KeyError):
        admin("revoke",device=first[0])
    item = dict(name="Sample",number="+1"+"2025550105")
    incoming = sync(db,*second,dict(addressBook=True,suggestContact=item),now)
    assert incoming["addressBook"][0]["pending"] and not incoming["policy"]["numbers"]
    state = admin("read")
    wait = dict(contactWait=incoming["contactStamp"])
    assert sync(db,*second,wait,now)=={"changed":False}
    with pytest.raises(ValueError):
        sync(db,second[0],first[1],wait,now)
    rid, = state["suggestions"]
    state = admin("review",request=rid,choice="child")
    assert sync(db,*second,wait,now)=={"changed":True}
    assert state["contacts"][0]["child"] == "Demo"
    assert not sync(db,*first,dict(addressBook=True),now)["addressBook"]
    state = admin("rules",child="Demo",changes=dict(texting="approved",end="20:30",apps={"org.example.reader":"allow"}))
    policy = sync(db,*second,dict(addressBook=True),now)["policy"]
    assert policy["numbers"] == [item["number"]]
    assert policy["end"] == "20:30" and policy["apps"]["org.example.reader"] == "allow"
    assert admin("read")["phones"][device]["status"] == "Settings pending"
    sync(db,*second,dict(status={"revision":state["revision"],"owner":False}),now)
    assert "Ordinary" in admin("read")["phones"][device]["status"]
    state = admin("revoke",device=device)
    with pytest.raises(ValueError):
        sync(db,*second,{},now)
    assert "policy" in sync(db,*first,{},now)
