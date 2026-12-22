from secrets import token_urlsafe
import pytest

from hosted.identity import initialize, dispatch
from hosted.portable import open_settings


def test_portable_after_cancellation(tmp_path):
    db = tmp_path/"stage.sqlite"
    initialize(db)
    now = 1800000000
    def new(user):
        return dispatch(db,"",dict(op="register",name=user,phrase=token_urlsafe(24)),now)
    state, key = new("source")
    def run(op,**fields):
        return dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],**fields),now)[0]
    state = run("child",name="Demo",profile="Young Kids")
    state = run("rules",child="Demo",changes={"end":"20:00","apps":{"org.example.reader":"allow"}})
    state = run("network",child="Demo",dns="safe.example.org",vpn="org.example.filter")
    state = run("contact",child="Demo",name="Example",family=False,number="+1"+"2025550100")
    state = run("subscribe",acceptAnnual=True)
    state = run("cancel",quote=1999)
    phrase = token_urlsafe(24)
    archive = run("export",archivePhrase=phrase)["action"]["archive"]
    assert archive != run("export",archivePhrase=phrase)["action"]["archive"]
    with pytest.raises(ValueError):
        open_settings(archive,token_urlsafe(24))
    with pytest.raises(ValueError):
        open_settings(archive[:90]+"!"+archive[91:],phrase)
    _,commands = open_settings(archive,phrase)
    assert [op for op,_ in commands]==["child","directory"]
    original = state
    state, key = new("destination")
    with pytest.raises(ValueError):
        run("import",archive=archive,archivePhrase=token_urlsafe(24))
    assert not run("read")["children"]
    state = run("import",archive=archive,archivePhrase=phrase)
    assert state["children"]==original["children"] and state["contacts"][0]["child"]=="Demo"
    assert state["available"] and state["plan"]["kind"]=="trial" and not state["phones"]
    assert [r[0] for r in state["events"]]==["trial"]
    with pytest.raises(ValueError):
        run("import",archive=archive,archivePhrase=phrase)


def test_linked_contact_restore(tmp_path):
    db = tmp_path/"family.sqlite"
    initialize(db)
    now = 1800000000
    state, key = dispatch(db,"",dict(op="register",name="source",phrase=token_urlsafe(24)),now)
    def run(op, **fields):
        return dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],**fields),now)[0]
    state = run("child",name="Example",profile="Young Kids",email="kid@example.org",number="+1"+"2025550102")
    state = run("parentContact",parent="source",name="Parent",address="Test Road")
    phrase = token_urlsafe(24)
    archive = run("export",archivePhrase=phrase)["action"]["archive"]
    state, key = dispatch(db,"",dict(op="register",name="destination",phrase=token_urlsafe(24)),now)
    state = run("import",archive=archive,archivePhrase=phrase)
    cards = state["familyCards"]
    assert cards["child:Example"]["email"] == "kid@example.org"
    assert cards["parent:destination"]["address"] == ""
    assert "parent:source" not in cards
    saved, = [k for k in cards if k.startswith("saved:")]
    assert cards[saved]["address"] == "Test Road"
    state = run("editChild",child="Example",name="Renamed",profile="Young Kids")
    assert len(state["contacts"]) == 1 and state["contacts"][0]["name"] == "Renamed"
