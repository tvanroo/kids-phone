import secrets

import pytest

from hosted.identity import dispatch, initialize, DAY


@pytest.fixture
def api(tmp_path):
    db = tmp_path / "stage.sqlite"
    initialize(db)
    def call(op, key="", at=0, **args):
        return dispatch(db, key, dict(op=op, **args), 1800000000+at)
    call.db = db
    return call


def register(api, name="primary"):
    return api("register",name=name,phrase=secrets.token_urlsafe(24))


def test_recovery_replaces_sessions_and_codes(api):
    with pytest.raises(ValueError):
        api("register",name="primary",phrase=secrets.token_hex(4)[:7])
    account, key = api("register",name="primary",phrase=secrets.token_hex(4))
    phrase = secrets.token_hex(4)
    invite = api("invite",key,name="guest",role="parent")[0]["invitation"]
    replacement, new = api("recover",name="primary",code=account["recovery"],phrase=phrase)
    assert replacement["recovery"] != account["recovery"]
    assert api("read",key)[0]["signedOut"]
    assert api("read",new)[0]["role"] == "owner"
    with pytest.raises(ValueError):
        api("recover",name="primary",code=account["recovery"],phrase=phrase)
    with pytest.raises(ValueError):
        api("join",name="guest",code=invite,phrase=phrase)
    api("logout",new)
    assert api("read",new)[0]["signedOut"]
    initialize(api.db)
    _, logged = api("login",name="PRIMARY",phrase=phrase)
    assert api("read",logged,at=DAY//2)[0]["signedOut"]
    for value in [phrase,key,logged,account["recovery"],replacement["recovery"],invite]:
        assert value.encode() not in api.db.read_bytes()


@pytest.mark.parametrize("role",["parent","viewer"])
def test_roles_invites_revocation_and_household_boundaries(api,role):
    a, key = register(api)
    b, other = register(api,"another")
    with pytest.raises(ValueError):
        api("invite",key,name="extra",role="owner")
    def invite():
        return api("invite",key,name="extra",role=role)[0]["invitation"]
    code = invite()
    def join(code, name="extra", at=0):
        return api("join",name=name,phrase=secrets.token_urlsafe(24),code=code,at=at)
    with pytest.raises(ValueError):
        join(code,"wrong")
    api("remove",key,name="extra")
    with pytest.raises(ValueError):
        join(code)
    code = invite()
    with pytest.raises(ValueError):
        join(code,at=DAY)
    newcode = invite()
    guest, session = join(newcode)
    assert ("parent:extra" in guest["familyCards"]) == (role=="parent")
    assert "parent:another" not in guest["familyCards"]
    assert guest["role"] == role and "events" not in guest and "members" not in guest
    assert guest["plan"]["id"] == a["plan"]["id"] != b["plan"]["id"]
    with pytest.raises(ValueError):
        join(newcode)
    for op in ("invite","subscribe","cancel","stop_renewal","remove","tick"):
        with pytest.raises(ValueError):
            api(op,session,period=a["plan"]["id"],acceptAnnual=True,name="primary",role="owner")
    args = dict(name="Demo",profile="Young Kids",revision=1)
    with pytest.raises(ValueError):
        api("child",session,period=b["plan"]["id"],**args)
    if role == "viewer":
        with pytest.raises(ValueError):
            api("addGroup",session,period=a["plan"]["id"],revision=guest["revision"],name="Team")
        with pytest.raises(ValueError):
            api("child",session,period=a["plan"]["id"],**args)
    else:
        api("child",session,period=a["plan"]["id"],**args)
        assert "Demo" in api("read",key)[0]["children"]
    assert not api("read",other)[0]["children"]
    api("remove",other,name="extra")
    assert api("read",session)[0]["role"] == role
    api("remove",key,name="extra")
    assert api("read",session)[0]["signedOut"]


def test_login_throttle(api):
    phrase = secrets.token_urlsafe(24)
    api("register",name="primary",phrase=phrase)
    for _ in range(5):
        with pytest.raises(ValueError):
            api("recover",name="primary",code=secrets.token_urlsafe(24),phrase=phrase)
    with pytest.raises(ValueError):
        api("login",name="primary",phrase=phrase)
    assert api("login",name="primary",phrase=phrase,at=300)[0]["role"] == "owner"


def test_link_revoked_on_recovery_and_expiry(api):
    owner, key = register(api)
    first = api("link",key)[0]["linkCode"]
    assert not api("read",key)[0]["linkCode"]
    assert api("read",key,at=300)[0]["linkStatus"] == "off"
    second = api("link",key,at=301)[0]["linkCode"]
    assert first != second
    replacement, _ = api("recover",name="primary",code=owner["recovery"],phrase=secrets.token_urlsafe(24),at=302)
    assert replacement["linkStatus"] == "off"


def test_delete_requires_owner_and_completed_cancellation(api):
    phrase = secrets.token_urlsafe(24)
    owner, key = api("register",name="primary",phrase=phrase)
    _, other = register(api,"other")
    code = api("invite",key,name="guest",role="parent")[0]["invitation"]
    _,guest = api("join",name="guest",code=code,phrase=secrets.token_urlsafe(24))
    paid = api("subscribe",key,period=owner["plan"]["id"],acceptAnnual=True)[0]
    period = paid["plan"]["id"]
    with pytest.raises(ValueError):
        api("erase",key,period=period,phrase=phrase)
    api("cancel",key,period=period,quote=1999)
    for session, candidate in ((guest,phrase),(key,secrets.token_urlsafe(24))):
        with pytest.raises(ValueError):
            api("erase",session,period=period,phrase=candidate)
    assert api("erase",key,period=period,phrase=phrase)[0]["signedOut"]
    assert api("read",guest)[0]["signedOut"]
    assert api("read",other)[0]["role"]=="owner"
    with pytest.raises(ValueError):
        api("login",name="primary",phrase=phrase)


def test_parent_card_permissions_and_removal(api):
    state, key = register(api)
    invite = api("invite", key, name="guest", role="parent")[0]
    assert "parent:guest" not in invite["familyCards"]
    _, guest = api("join", name="guest", code=invite["invitation"], phrase=secrets.token_urlsafe(24))
    def change(op, **fields):
        return api(op, guest, period=state["plan"]["id"], revision=state["revision"], **fields)[0]
    state = change("child", name="Sample", profile="Young Kids")
    with pytest.raises(ValueError):
        change("deleteChild", child="Sample")
    with pytest.raises(ValueError):
        change("parentContact", parent="primary", name="Other")
    state = change("parentContact", parent="guest", name="Example", number="+1"+"2025550106")
    assert state["contacts"][0]["name"] == "Example"
    removed = api("remove", key, name="guest")[0]
    assert "parent:guest" not in removed["familyCards"]
    assert not removed["contacts"] and not api("read",key)[0]["contacts"]


def test_catalog_shared_without_assignment(api,monkeypatch):
    first,key=register(api)
    second,other=register(api,"second")
    pkg="org.example.sample"
    monkeypatch.setattr("hosted.catalog.verify",lambda p:"Public sample")
    api("listing",key,package=pkg,period=first["plan"]["id"])
    current=api("read",other)[0]
    assert current["catalog"][pkg]=="Public sample" and current["studio"]==second["studio"]
    assert current["revision"]==second["revision"]


def test_network_permissions_and_validation(api):
    state,key=register(api)
    period=state["plan"]["id"]
    state=api("child",key,name="Demo",profile="Young Kids",revision=state["revision"],period=period)[0]
    def member(name,role):
        code=api("invite",key,name=name,role=role)[0]["invitation"]
        return api("join",name=name,code=code,phrase=secrets.token_urlsafe(24))[1]
    parent=member("otherparent","parent")
    viewer=member("observer","viewer")
    def change(session,dns="safe.example.org",vpn="org.example.filter"):
        return api("network",session,period=period,revision=state["revision"],child="Demo",dns=dns,vpn=vpn)[0]
    for host in ("https://example.org","a..example","-bad.example","a"*64+".org","1.1.1.1",None):
        with pytest.raises(ValueError):
            change(parent,dns=host)
    for pkg in ("org.kidsphone.agent","bad name",False):
        with pytest.raises(ValueError):
            change(parent,vpn=pkg)
    with pytest.raises(ValueError):
        change(viewer)
    state=change(parent)
    assert state["rules"]["Demo"]["dns"]=="safe.example.org"
    visible=api("read",viewer)[0]
    assert "dns" not in visible["rules"]["Demo"]
    assert "vpn" not in visible["children"]["Demo"]["overrides"]
    assert api("read",key)[0]["rules"]["Demo"]["vpn"]=="org.example.filter"


def test_directory_edits_scope_and_authorization(api):
    state, owner = register(api)
    def invite(name, role):
        code = api("invite", owner, name=name, role=role)[0]["invitation"]
        return api("join", name=name, code=code, phrase=secrets.token_urlsafe(24))[1]
    parent = invite("second", "parent")
    viewer = invite("guest", "viewer")
    def change(op, actor=parent, **fields):
        return api(op, actor, period=state["plan"]["id"], revision=state["revision"], **fields)[0]
    for name in ("First", "Second"):
        state = change("child", name=name, profile="Young Kids")
    linked = "+1"+"2025550101"
    state = change("parentContact", parent="second", name="Parent", number=linked)
    card = state["contacts"][0]["id"]
    fields = dict(name="Coach", number="+1"+"2025550102")
    state = change("contact", family=True, child="First", **fields)
    cid = next(c["id"] for c in state["contacts"] if c["number"] == fields["number"])
    for child, group in (("First", "Friends"), ("Second", "School")):
        state = change("groups", child=child, id=cid, groups=[group])
    rev = state["revision"]
    for op in ("removeContact", "editContact"):
        for actor, target in ((viewer, cid), (owner, card), (parent, "missing")):
            with pytest.raises(ValueError):
                change(op, actor, id=target, scope=None, **fields)
    with pytest.raises(ValueError):
        change("editContact", id=cid, scope=None, name="Duplicate", number=linked)
    state = change("editContact", id=cid, scope=None, address="Example Road", **fields)
    def entry():
        return next(c for c in state["contacts"] if c["id"] == cid)
    assert entry()["memberships"] == {"First":["Friends"], "Second":["School"]}
    with pytest.raises(ValueError):
        api("removeContact", parent, period=state["plan"]["id"], revision=rev, id=cid)
    state = change("editContact", id=cid, scope="Second", **fields)
    assert entry()["memberships"] == {"Second":["School"]}
    assert not state["children"]["First"]["numbers"]
    with pytest.raises(ValueError):
        change("editContact", id=cid, scope="First", **fields)
    state = change("editContact", id=cid, scope=None, **fields)
    assert entry()["memberships"] == {"Second":["School"]}
    state = change("editContact", id=cid, scope=None, name="New", number="+1"+"2025550103")
    assert not any(entry()["memberships"].values())
    for name in ("First", "Second"):
        state = change("deleteChild", owner, child=name)
    state = change("editContact", id=cid, scope=None, **fields)
    assert entry()["number"] == fields["number"]
    state = change("removeContact", id=cid)
    assert [c["id"] for c in state["contacts"]] == [card]
