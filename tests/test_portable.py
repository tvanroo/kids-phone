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
    state = run("rules",child="Demo",changes={"onlineMinutes":1,"offlineMinutes":1440,"end":"20:00","apps":{"org.example.reader":"allow"}})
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
    assert state["children"]["Demo"]["overrides"]["onlineMinutes"]==1 and state["children"]["Demo"]["overrides"]["offlineMinutes"]==1440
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
    state = run("country",country="GB")
    state = run("parentContact",parent="source",name="Parent",address="Test Road")
    phrase = token_urlsafe(24)
    archive = run("export",archivePhrase=phrase)["action"]["archive"]
    state, key = dispatch(db,"",dict(op="register",name="destination",phrase=token_urlsafe(24)),now)
    state = run("import",archive=archive,archivePhrase=phrase)
    from custom_components.kids_phone.portable import prepare
    home,preview=prepare("local",archive,phrase)
    assert state["contactCountry"]==home["directory"]["country"]=="GB"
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


def test_ha_return_preserves_child_audiences_without_transferring_accounts():
    from copy import deepcopy
    from custom_components.kids_phone.policy import Household, initial, effective
    from custom_components.kids_phone.portable import export_family
    from hosted.studio import change,compile_child
    h=Household(initial("local"))
    home=h.state
    number="+1"+"2025550133"
    unnamed="+1"+"2025550134"
    for child in ("A","B"):
        h.admin("local","child",dict(name=child,profile="Young Kids",numbers=[unnamed]))
    h.admin("local","directory",dict(action="save",name="Coach",number=number,child="A",family=True,
                                      groups=["Parents"],expectedRevision=home["revision"]))
    change(home,dict(op="period",item=dict(name="School",days=[1],start="08:00",end="15:00",priority=1)))
    period,=home["studio"]["periods"]
    for child in ("A","B"):
        change(home,dict(op="assign",child=child,rows={"everyday":{"contacts":"2"},
                                                      period:{"contacts":"1","messages":"1"}}))
    h.admin("local","directory",dict(action="country",country="US",expectedRevision=home["revision"]))
    home["profiles"]["Young Kids"].update(end="18:00",offlineMinutes=3,onlineMinutes=25)
    home["children"]["B"]["overrides"].update(onlineMinutes=15,offlineMinutes=8)
    home["devices"]={"private":{}}
    home["requests"]={"private":{}}
    before=deepcopy(home)
    phrase=token_urlsafe(24)
    blob=export_family(home,phrase)
    assert home==before
    restored,_=open_settings(blob,phrase)
    assert restored["directory"]["country"]=="US"
    assert not restored["requests"] and not restored["devices"] and set(restored["permissions"])=={"owner"}
    for child in ("A","B"):
        for key in ("onlineMinutes","offlineMinutes"):
            assert effective(restored,child)[key]==effective(home,child)[key]
        assert effective(restored,child)["end"]=="18:00"
        assert effective(restored,child)["numbers"]==sorted([number,unnamed])
        source=compile_child(home,child)
        target=compile_child(restored,child,parent_group=False)
        assert source["rows"]==target["rows"] and source["periods"]==target["periods"]
        for row in source["rows"].values():
            def audience(plan):
                selected=plan["policies"]["contacts"][row["contacts"]]
                return {n for n,tags in plan["tags"].items() if set(tags)&set(selected)}
            assert audience(source)==audience(target)
    for field in ("textPlans","restoreHold","restorePending"):
        with pytest.raises(ValueError):
            export_family(dict(home,**{field:{"A":{}}}),phrase)
    home["profiles"]["Young Kids"]["staleMinutes"]=3
    with pytest.raises(ValueError):
        export_family(home,phrase)


@pytest.mark.parametrize("field,bad", [("onlineMinutes",True),("offlineMinutes",0),
                                        ("onlineMinutes",1441),("offlineMinutes","5")])
def test_invalid_parent_timers_rejected_by_both_destinations(field,bad):
    from custom_components.kids_phone.policy import Household, initial
    from custom_components.kids_phone.portable import prepare
    from hosted.portable import seal
    home=Household(initial("owner"))
    home.admin("owner","child",dict(name="Demo",profile="Young Kids"))
    home.state["children"]["Demo"]["overrides"][field]=bad
    phrase=token_urlsafe(24)
    blob=seal(home.state,phrase)
    with pytest.raises(ValueError):
        prepare("local",blob,phrase)
    with pytest.raises(ValueError):
        open_settings(blob,phrase)


def test_weekly_breaks_survive_both_transfers():
    from custom_components.kids_phone.policy import Household, initial, effective
    from custom_components.kids_phone.portable import export_family, prepare
    from hosted.portable import seal
    h=Household(initial("local"))
    base=dict(start="16:00",end="17:00",days=[1,3,5])
    weekend=dict(base,days=[6,7])
    h.admin("local","profile",dict(name="Young Kids",settings={"breaks":[base]}))
    expected={"First":[base],"Second":[weekend],"Third":[]}
    for child in expected:
        overrides={} if child=="First" else dict(breaks=expected[child])
        h.admin("local","child",dict(name=child,profile="Young Kids",overrides=overrides))
    phrase=token_urlsafe(24)
    hosted,_=open_settings(export_family(h.state,phrase),phrase)
    returned,summary=prepare("destination",seal(hosted,phrase),phrase)
    assert summary["weeklyBreaks"]==2
    for home in (hosted,returned):
        assert {name:effective(home,name)["breaks"] for name in expected}==expected
    assert "breaks" not in h.state["children"]["First"]["overrides"]


def test_overlapping_breaks_refused_before_restore():
    from custom_components.kids_phone.policy import Household, initial
    from custom_components.kids_phone.portable import prepare
    from hosted.portable import seal
    home=Household(initial("owner"))
    home.admin("owner","child",dict(name="Demo",profile="Young Kids"))
    base=dict(start="16:00",end="17:00",days=[1,3,5])
    home.state["children"]["Demo"]["overrides"]["breaks"]=[base,dict(base,days=[3])]
    phrase=token_urlsafe(24)
    archive=seal(home.state,phrase)
    with pytest.raises(ValueError):
        prepare("local",archive,phrase)
    with pytest.raises(ValueError):
        open_settings(archive,phrase)


def test_hosted_break_edit_preserves_siblings_and_rejects_stale_or_invalid_changes(tmp_path):
    db=tmp_path/"weekly.sqlite"
    initialize(db)
    now=1800000000
    state,key=dispatch(db,"",dict(op="register",name="example",phrase=token_urlsafe(24)),now)
    def edit(op,**fields):
        return dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],**fields),now)[0]
    for name in ("First","Second"):
        state=edit("child",name=name,profile="Young Kids")
    rule=dict(days=[1,3],start="17:00",end="18:00")
    changed=edit("rules",child="First",changes={"breaks":[rule]})
    with pytest.raises(ValueError):
        edit("rules",child="First",changes={"breaks":[]})
    state=changed
    for bad in ([rule,rule],[dict(rule,days=[])],None):
        with pytest.raises(ValueError):
            edit("rules",child="First",changes={"breaks":bad})
    current=edit("read")
    assert current["revision"]==state["revision"]
    assert current["rules"]["First"]["breaks"]==[rule] and current["rules"]["Second"]["breaks"]==[]
    state=edit("rules",child="First",changes={"breaks":[]})
    assert state["rules"]["First"]["breaks"]==[]


def test_schedule_request_settings_transfer_without_other_request_rights():
    from custom_components.kids_phone.policy import Household, initial, effective
    from custom_components.kids_phone.portable import export_family, prepare
    from hosted.portable import seal
    h=Household(initial("owner"))
    rule=dict(enabled=True,minutes=12,expires=7,cooldown=4)
    h.admin("owner","child",dict(name="Demo",profile="Young Kids",overrides=dict(requests=dict(schedule=rule))))
    phrase=token_urlsafe(24)
    hosted,_=open_settings(export_family(h.state,phrase),phrase)
    restored,_=prepare("other",seal(hosted,phrase),phrase)
    assert effective(restored,"Demo")["requests"]==effective(h.state,"Demo")["requests"]
    for bad in (dict(schedule=dict(permanent=True)),dict(app=dict(enabled=True)),dict(schedule=dict(enabled=1))):
        h.state["children"]["Demo"]["overrides"]["requests"]=bad
        archive=seal(h.state,phrase)
        with pytest.raises(ValueError):
            open_settings(archive,phrase)
        with pytest.raises(ValueError):
            prepare("other",archive,phrase)
