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
    from custom_components.kids_phone.portable import prepare
    home,preview=prepare("local",archive,phrase)
    assert preview["skipped"]==1 and preview["contacts"]==1
    assert set(home["permissions"])=={"local"} and "cards" not in home
    assert all("email" not in e for e in home["directory"]["entries"])
    cards = state["familyCards"]
    assert cards["child:Example"]["email"] == "kid@example.org"
    assert cards["parent:destination"]["address"] == ""
    assert "parent:source" not in cards
    saved, = [k for k in cards if k.startswith("saved:")]
    assert cards[saved]["address"] == "Test Road"
    state = run("editChild",child="Example",name="Renamed",profile="Young Kids")
    assert len(state["contacts"]) == 1 and state["contacts"][0]["name"] == "Renamed"


def test_shared_group_policy_and_schedule_survive_restore(tmp_path):
    from hosted.studio import compile_child
    db = tmp_path/"groups.sqlite"
    initialize(db)
    now = 1800000000
    def new(user):
        return dispatch(db,"",dict(op="register",name=user,phrase=token_urlsafe(24)),now)
    state,key=new("source")
    def run(op,**fields):
        return dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],**fields),now)[0]
    for child in ["First","Second"]:
        state=run("child",name=child,profile="Young Kids")
    state=run("addGroup",name="Team")
    for invalid in ["team","Parents","all","Family","", "x"*33]:
        with pytest.raises(ValueError):
            run("addGroup",name=invalid)
    number="+1"+"2025550104"
    state=run("contact",child="First",family=True,name="Coach",number=number)
    state=run("groups",child="First",id=state["contacts"][0]["id"],groups=["Team","Friends"])
    state=run("policy",kind="contacts",item=dict(name="Practice",value=["Team"]))
    policy=next(k for k,p in state["studio"]["policies"]["contacts"].items() if p["name"]=="Practice")
    state=run("period",item=dict(name="Training",days=[1,2],start="15:00",end="17:00",priority=30))
    period,=state["studio"]["periods"]
    for child in ["First","Second"]:
        state=run("assign",child=child,rows={"everyday":{"contacts":"1"},period:{"contacts":policy,"messages":"1"}})
    phrase=token_urlsafe(24)
    backup=run("export",archivePhrase=phrase)["action"]["archive"]
    from custom_components.kids_phone.portable import prepare
    imported,summary=prepare("local",backup,phrase)
    assert imported["studio"]==state["studio"] and summary["periods"]==1
    assert "Team" in compile_child(imported,"First")["tags"][number]
    assert "Team" not in compile_child(imported,"Second")["tags"][number]
    original=state
    state,key=new("destination")
    state=run("import",archive=backup,archivePhrase=phrase)
    assert state["studio"]==original["studio"] and state["groups"]==original["groups"]
    home,_=open_settings(backup,phrase)
    assert "Team" in compile_child(home,"First",parent_group=False)["tags"][number]
    assert "Team" not in compile_child(home,"Second",parent_group=False)["tags"][number]
    for op,args in [("period",dict(item=dict(name="Quiet",days=[3],start="15:00",end="17:00",priority=5))),
                    ("addGroup",dict(name="Local")),("policy",dict(kind="messages",item=dict(name="Quiet",value="off")))]:
        state,key=new("existing"+op.lower())
        state=run(op,**args)
        assert not state["canRestore"]
        with pytest.raises(ValueError):
            run("import",archive=backup,archivePhrase=phrase)
        assert run("read")["studio"]==state["studio"] and run("read")["groups"]==state["groups"]


def test_import_does_not_turn_hosted_groups_into_trusted_parents():
    from custom_components.kids_phone.policy import Household, initial
    from custom_components.kids_phone.portable import prepare,eligible
    from hosted.portable import seal
    from hosted.studio import change,compile_child
    h=Household(initial("owner"))
    h.admin("owner","child",dict(name="Demo",profile="Young Kids"))
    number="+1"+"2025550119"
    h.admin("owner","directory",dict(action="group",name="Imported parents",expectedRevision=h.state["revision"]))
    h.admin("owner","directory",dict(action="save",name="Sample",child="Demo",number=number,
            family=True,groups=["Parents"],expectedRevision=h.state["revision"]))
    change(h.state,dict(op="policy",kind="contacts",id="1",item=dict(name="Custom",value=["Parents"])))
    change(h.state,dict(op="assign",child="Demo",rows={"everyday":{"contacts":"1"}}))
    phrase=token_urlsafe(24)
    imported,summary=prepare("local",seal(h.state,phrase),phrase)
    assert summary["renamed"]=="Imported parents 2"
    plan=compile_child(imported,"Demo")
    assert plan["policies"]["contacts"]["1"]==[summary["renamed"]]
    assert set(plan["tags"][number])=={"family",summary["renamed"]}
    assert not eligible(Household(imported),"local")
    blank=Household(dict(initial("local"),ownerGrant="local"))
    assert eligible(blank,"local")
    blank.state["permissions"]["other"]=[]
    assert not eligible(blank,"local")
