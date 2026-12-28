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
            pair_state = admin("pair",child="Demo")
            ticket = json.loads(encode.call_args.args[0])["ticket"]
            assert json.loads(pair_state["action"]["payload"])["ticket"] == ticket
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
    previous=sync(db,*second,dict(addressBook=True),now)
    assert "contactCountry" not in previous
    with pytest.raises(ValueError):
        admin("country",country="ZZ")
    state=admin("country",country="GB")
    assert state["contactCountry"]=="GB"
    with pytest.raises(ValueError):
        admin("contact",child="Demo",family=True,name="Ignored",number="+1"+"2025550199",suggestedCountry="US")
    assert admin("read")["contactCountry"]=="GB" and not admin("read")["contacts"]
    assert sync(db,*second,dict(contactWait=previous["contactStamp"]),now)=={"changed":True}
    assert "contactCountry" not in sync(db,*first,dict(addressBook=True),now)
    item = dict(name="Sample",number="+1"+"2025550105")
    draft = dict(addressBook=True,suggestContact=item,contactSubmission="a"*32)
    assert sync(db,*second,draft,now)["contactReceipt"]=="a"*32
    lost, = admin("read")["suggestions"]
    admin("review",request=lost,choice="decline")
    retry = sync(db,*second,draft,now)
    assert retry["contactReceipt"]=="a"*32 and not retry["addressBook"]
    assert not admin("read")["suggestions"]
    incoming = sync(db,*second,dict(draft,contactSubmission="b"*32),now)
    assert incoming["contactCountry"]=="GB"
    assert incoming["addressBook"][0]["pending"] and not incoming["policy"]["numbers"]
    state = admin("read")
    wait = dict(contactWait=incoming["contactStamp"])
    assert sync(db,*second,wait,now)=={"changed":False}
    with pytest.raises(ValueError):
        sync(db,second[0],first[1],wait,now)
    rid, = state["suggestions"]
    with pytest.raises(ValueError):
        admin("review",request=rid,choice="child",groups=["Missing"])
    assert rid in admin("read")["suggestions"]
    state = admin("review",request=rid,choice="child",groups=["Friends"])
    assert state["contacts"][0]["memberships"]=={"Demo":["Friends"]}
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
    assert admin("read")["phones"][device]["network"]=="ordinary"
    prior=state["revision"]
    state=admin("network",child="Demo",dns="FILTER.Example.org",vpn="org.example.filter")
    assert state["phones"][device]["network"]=="pending"
    delivered=sync(db,*second,{},now)["policy"]
    assert (delivered["dns"],delivered["vpn"],delivered["end"])==("filter.example.org","org.example.filter","20:30")
    assert sync(db,*first,{},now)["policy"]["vpn"]==""
    with pytest.raises(ValueError):
        dispatch(db,key,dict(op="network",period=state["plan"]["id"],child="Demo",inherit=True,revision=prior),now)
    def report(**change):
        status=dict(owner=True,revision=state["revision"],dns=True,vpn=True,vpnConfigured=True,
                    networkJournal=True,networkSetupMatches=True)
        sync(db,*second,dict(status={**status,**change}),now)
        return admin("read")["phones"][device]["network"]
    assert report()=="matched"
    assert report(networkSetupMatches=False)=="review"
    assert report(networkSetupMatches=1)=="unknown"
    assert report(vpnConfigured=False)=="review"
    assert report(networkJournal=False)=="setup"
    assert report(dns=False,revision=prior)=="pending"
    state=admin("network",child="Demo",inherit=True)
    assert state["rules"]["Demo"]["dns"]=="family.cloudflare-dns.com"
    assert state["rules"]["Demo"]["end"]=="20:30"
    assert not {"dns","vpn"} & state["children"]["Demo"]["overrides"].keys()
    state = admin("assign",child="Demo",rows={"everyday":{"optional":"1"}})
    sync(db,*second,dict(studioStatus=dict(period="Everyday",revision=state["revision"],
        apps={"com.apple.android.music":"requested","org.example.private":"installed"})),now)
    assert admin("read")["phones"][device]["studioStatus"]["apps"]=={"com.apple.android.music":"requested"}
    state = admin("assign",child="Demo",rows={"everyday":{"optional":"1","background":"1"}})
    companion="io.homeassistant.companion.android"
    music="com.apple.android.music"
    def report(period,apps):
        return sync(db,*second,dict(studioStatus=dict(period=period,revision=state["revision"],apps=apps)),now)
    reply=report("Everyday",{companion:"locationLimited",music:"locationGranted","org.other":"installed"})
    assert reply["studio"]["appNames"]=={music:"Apple Music",companion:"Home Assistant"}
    report([], {})
    assert admin("read")["phones"][device]["studioStatus"]["apps"]=={companion:"locationLimited"}
    cid = state["contacts"][0]["id"]
    before = sync(db,*second,dict(addressBook=True),now)
    state = admin("editContact",id=cid,scope=None,address="Updated Road",**item)
    assert sync(db,*second,dict(contactWait=before["contactStamp"]),now)=={"changed":True}
    edited = sync(db,*second,dict(addressBook=True),now)
    assert edited["addressBook"] == [dict(item,address="Updated Road")]
    assert edited["policy"]["approvalPeriods"] == before["policy"]["approvalPeriods"]
    state = admin("removeContact",id=cid)
    removed = sync(db,*second,dict(addressBook=True),now)
    assert not removed["addressBook"] and not removed["policy"]["numbers"]
    assert item["number"] not in removed["policy"]["approvalPeriods"]
    state = admin("revoke",device=device)
    with pytest.raises(ValueError):
        sync(db,*second,{},now)
    assert "policy" in sync(db,*first,{},now)


def test_linked_family_and_delete(tmp_path):
    db = tmp_path/"family.sqlite"
    initialize(db)
    now = int(time.time())
    state, key = dispatch(db,"",dict(op="register",name="owner",phrase=secrets.token_urlsafe(24)),now)

    def admin(op, **fields):
        nonlocal state
        state = dispatch(db,key,dict(op=op,period=state["plan"]["id"],revision=state["revision"],
                                     **fields),now,["https://example.org"])[0]
        return state

    assert set(state["familyCards"]) == {"parent:owner"}
    parent = "+1"+"2025550101"
    kid = "+1"+"2025550102"
    admin("parentContact",parent="owner",name="Parent",number=parent)
    admin("child",name="Demo",profile="Young Kids",number=kid,email="demo@example.org")
    admin("child",name="Sibling",profile="Young Kids")
    admin("rules",child="Demo",changes={"end":"20:30"})
    admin("contact",child="Demo",family=False,name="Friend",number="+1"+"2025550103")
    with patch("segno.make") as encode:
        admin("pair",child="Demo")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    phone = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db,*phone,dict(ticket=ticket),now)
    admin("confirm",device=phone[0],confirmation=pending["confirmation"])
    sync(db,*phone,dict(addressBook=True,suggestContact=dict(name="New",number="+1"+"2025550104")),now)
    with patch("segno.make") as encode:
        admin("pair",child="Demo")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    for changes in (dict(name="Sibling"),dict(name="Renamed",number=parent),dict(name="Demo",email="bad")):
        with pytest.raises(ValueError):
            admin("editChild",child="Demo",profile="Young Kids",**changes)
    admin("editChild",child="Demo",name="Renamed",profile="Young Kids",address="Example Street")
    assert state["rules"]["Renamed"]["end"] == "20:30"
    assert state["phones"][phone[0]]["child"] == "Renamed"
    assert next(iter(state["suggestions"].values()))["child"] == "Renamed"
    assert state["familyCards"]["child:Renamed"]["email"] == "demo@example.org"
    response = sync(db,*phone,dict(addressBook=True),now)
    assert {c["name"] for c in response["addressBook"]} == {"Parent","Renamed","Friend","New"}
    assert any(c.get("address")=="Example St" for c in response["addressBook"])
    admin("deleteChild",child="Renamed")
    assert set(state["children"]) == {"Sibling"}
    assert not state["phones"] and not state["suggestions"]
    assert [c["number"] for c in state["contacts"]] == [parent]
    with pytest.raises(ValueError):
        sync(db,*phone,{},now)
    with pytest.raises(ValueError):
        sync(db,*phone,dict(ticket=ticket),now)


def test_owner_requires_current_lock_and_all_safeguards():
    from hosted.phones import summary
    status=dict(revision=5,owner=True,managed=True,home=True,kiosk=True,activityGuard=True,
                systemGuard=True,parent=False,lockInterrupted=False)
    record=dict(child="Demo",confirmed=True,last=1000,status=status)
    home=dict(revision=5,devices={"demo":record})
    def locked(now=1000):
        return summary(home,now)["demo"]["status"]=="Phone reported a locked kiosk"
    assert locked() and not locked(1900) and not locked(999)
    for key in status:
        record["status"]={k:v for k,v in status.items() if k!=key}
        assert not locked()
        record["status"]=dict(status,**{key:4 if key=="revision" else not status[key]})
        assert not locked()


def test_restore_hold_withdraws_every_protection_claim_even_when_revisions_match():
    from hosted.phones import summary
    status=dict(revision=5,owner=True,managed=True,home=True,kiosk=True,activityGuard=True,
                systemGuard=True,parent=False,lockInterrupted=False,exactAlarms=True,
                sms=True,smsRead=True,smsReceive=True,smsSend=True)
    record=dict(child="Demo",confirmed=True,last=1000,status=status,rollbackDetected=True,
                studioObserved=1000,studioStatus=dict(revision=5,period="Everyday",apps={}))
    home=dict(revision=5,devices={"demo":record},studio={"assignments":{"Demo":{}}})
    phone=summary(home,1000)["demo"]
    assert phone["status"]=="Recovery required" and phone["settingsReceipt"]=="hold"
    assert phone["network"]=="pending" and phone["timerAccess"] is None
    assert "smsAccess" not in phone and "agentTexting" not in phone and "studioStatus" not in phone
    record["rollbackDetected"]=False
    status["revision"]=5.0
    phone=summary(home,1000)["demo"]
    assert "locked kiosk" not in phone["status"]
    assert phone["network"]=="pending" and phone["settingsReceipt"]=="missing"


def test_legacy_sms_report_is_ignored_cleanly():
    from hosted.phones import summary
    keys=dict(sms=True,smsRead=True,smsReceive=True,smsSend=False,smsLine=True,
              textingModes=True,agentTexting="receive")
    report=dict(keys,revision=5,owner=True,managed=True,home=True,kiosk=True,
                activityGuard=True,systemGuard=True,parent=False,lockInterrupted=False)
    phone=dict(confirmed=True,child="Demo",status=report,last=1000)
    home=dict(devices={"one":phone},revision=5)
    entry=summary(home,1000)["one"]
    assert entry["status"]=="Phone reported a locked kiosk"
    assert "smsAccess" not in entry and "agentTexting" not in entry
    phone["rollbackDetected"]=True
    entry=summary(home,1000)["one"]
    assert entry["status"]=="Recovery required"
    assert "smsAccess" not in entry and "agentTexting" not in entry


def test_alarm_warning_requires_recent_owner_report():
    from hosted.phones import summary
    status=dict(revision=5,owner=True,exactAlarms=False)
    record=dict(child="Demo",confirmed=True,last=1000,status=status)
    home=dict(revision=5,devices={"demo":record})

    def phone(now=1000):
        return summary(home,now)["demo"]

    assert phone()["timerAccess"] is False
    status["exactAlarms"]=True
    assert phone()["timerAccess"] is True
    for now in (999,1900):
        assert phone(now)["timerAccess"] is None
    status["revision"]=4
    assert phone()["timerAccess"] is None
    status["revision"]=5
    status["exactAlarms"]=1
    assert phone()["timerAccess"] is None
    del status["exactAlarms"]
    assert phone()["timerAccess"] is None
    status["owner"]=False
    assert "timerAccess" not in phone()


def test_hosted_parent_access_boundary(tmp_path):
    db=tmp_path/"access.sqlite"
    initialize(db)
    now=int(time.time())
    phrase=secrets.token_urlsafe(24)
    state,key=dispatch(db,"",dict(op="register",name="primary",phrase=phrase),now)

    def call(op, session=key, **args):
        body=dict(op=op,period=state["plan"]["id"],revision=state["revision"])
        return dispatch(db,session,{**body,**args},now,["https://example.org"])[0]

    def join(role):
        code=call("invite",name=role,role=role)["invitation"]
        return dispatch(db,"",dict(op="join",name=role,phrase=phrase,code=code),now)[1]

    state=call("child",name="Demo",profile="Young Kids")
    viewer,parent=join("viewer"),join("parent")
    with patch("segno.make") as encoder:
        call("pair",child="Demo")
        ticket=json.loads(encoder.call_args.args[0])["ticket"]
    device,proof=secrets.token_hex(16),secrets.token_hex(32)
    code=sync(db,device,proof,dict(ticket=ticket),now)["confirmation"]
    state=call("confirm",device=device,confirmation=code)

    def request(reader=parent):
        rid=secrets.token_hex(16)
        body=dict(kind="unlock",request=rid)
        assert sync(db,device,proof,body,now)["decision"]["state"]=="pending"
        item=call("read",reader)["unlocks"][rid]
        assert item["device"]==device and item["child"]=="Demo"
        return body,dict(item,request=rid,approve=True,phrase=phrase)

    body,decision=request()
    assert not call("read",viewer)["unlocks"]
    with pytest.raises(ValueError):
        call("parentAccess",viewer,**decision)
    for change in (dict(phrase=secrets.token_urlsafe(24)),dict(minutes=0),dict(minutes=16),
                   dict(minutes=True),dict(child="Other"),dict(device=secrets.token_hex(16)),
                   dict(until=decision["until"]+1),dict(revision=0),dict(approve=1)):
        with pytest.raises(ValueError):
            call("parentAccess",parent,**{**decision,**change})
    other,outsider=dispatch(db,"",dict(op="register",name="other",phrase=phrase),now)
    with pytest.raises(ValueError):
        call("parentAccess",outsider,**dict(decision,period=other["plan"]["id"],revision=other["revision"]))
    with patch("hosted.phones.time.time",return_value=decision["until"]):
        assert not call("read")["unlocks"]
        with pytest.raises(ValueError):
            call("parentAccess",**decision)
    call("parentAccess",**dict(decision,approve=False))
    assert sync(db,device,proof,body,now)["decision"]["state"]=="denied"
    with pytest.raises(ValueError):
        call("parentAccess",**decision)
    body,decision=request()
    result=call("parentAccess",parent,**dict(decision,minutes=2))
    assert not result["unlocks"] and phrase not in json.dumps(result)
    reply=sync(db,device,proof,body,now)["decision"]
    assert reply["state"]=="approved" and reply["minutes"]==2 and "issuer" not in reply
    with pytest.raises(ValueError):
        call("parentAccess",parent,**decision)
    approval=result["unlockApprovals"][body["request"]]
    assert set(approval)=={"device","until","child","minutes"}
    assert not call("read",viewer)["unlockApprovals"]
    for who in (viewer,outsider):
        with pytest.raises(ValueError):
            call("withdrawAccess",who,request=body["request"],**approval)
    with pytest.raises(ValueError):
        call("withdrawAccess",request=body["request"],**dict(approval,minutes=1))
    assert not call("withdrawAccess",request=body["request"],**approval)["unlockApprovals"]
    assert sync(db,device,proof,body,now)["decision"]["state"]=="expired"
    body,decision=request()
    call("parentAccess",parent,**dict(decision,minutes=2))
    call("remove",name="parent")
    assert sync(db,device,proof,body,now)["decision"]["state"]=="expired"
    body,decision=request(key)
    call("parentAccess",**dict(decision,minutes=5))
    for bad in [True,0,-1,1441,"5",2.5]:
        with pytest.raises(ValueError):
            call("rules",child="Demo",changes={"onlineMinutes":bad})
    limits=dict(onlineMinutes=3,offlineMinutes=7)
    with pytest.raises(ValueError):
        call("rules",viewer,child="Demo",changes=limits)
    state=call("rules",child="Demo",changes=limits)
    view=call("read",viewer)
    assert not set(limits).intersection(view["children"]["Demo"]["overrides"])
    assert "parentDefaults" not in view["rules"]["Demo"]
    wire=sync(db,device,proof,body,now)
    assert wire["decision"]["state"]=="expired"
    assert all(wire["policy"][k]==v for k,v in limits.items())
    state=call("rules",child="Demo",changes=dict.fromkeys(limits))
    assert not set(limits).intersection(state["children"]["Demo"]["overrides"])
    wire=sync(db,device,proof,body,now)
    assert wire["decision"]["state"]=="expired"
    assert all(wire["policy"][k]==15 for k in limits)

    body,decision=request(key)
    for _ in range(5):
        with pytest.raises(ValueError):
            call("parentAccess",**dict(decision,phrase=secrets.token_urlsafe(24)))
    with pytest.raises(ValueError):
        call("parentAccess",**decision)
    assert decision["request"] in call("read")["unlocks"]
    now+=300  # Advance the account rate-limit clock independently of phone time.
    assert not call("parentAccess",**decision)["unlocks"]


def test_settings_receipts_distinguish_download_from_confirmation():
    from hosted.phones import summary
    now = 1800000000
    home = dict(revision=8, devices={}, children={})
    def receipt(age, revision, held=False):
        home["devices"]["sample"] = dict(confirmed=True, child="Demo", last=now-age,
                                         status=dict(revision=revision), rollbackDetected=held)
        return summary(home, now)["sample"]["settingsReceipt"]
    assert receipt(0, None) == "missing"
    assert receipt(1, True) == "missing"
    assert receipt(0, 7) == receipt(900, 7) == "pending"
    assert receipt(899, 8) == "current"
    assert receipt(900, 8) == receipt(-1, 8) == "stale"
    assert receipt(1, 8, True) == "hold"


def test_legacy_agent_texting_omitted_from_summary():
    from hosted.phones import summary
    status = dict(revision=3, parent=False, textingModes=True, agentTexting="receive", sms=False)
    phone = dict(confirmed=True, child="Demo", last=1000, status=status)
    home = dict(devices={"one":phone}, revision=3)
    for now in (999,1000,1899,1900):
        entry = summary(home,now)["one"]
        assert "agentTexting" not in entry and "smsAccess" not in entry


def test_dialer_check_requires_recent_matching_boolean():
    from hosted.phones import summary
    phone=dict(confirmed=True,child="Demo",last=1000,status={"revision":3})
    home=dict(devices={"one":phone},revision=3)
    def observed(now=1000):
        return summary(home,now)["one"]["dialerReady"]
    assert observed() is None
    for value in (False,True,0,1,"yes",None):
        phone["status"]["dialerReady"]=value
        assert observed() is (value if type(value) is bool else None)
    phone["status"]["dialerReady"]=True
    assert observed(999) is None and observed(1900) is None
    phone["rollbackDetected"]=True
    assert observed() is None
    phone["rollbackDetected"]=False
    phone["status"]["revision"]=2
    assert observed() is None


def test_weekly_break_support_requires_current_boolean_report():
    from hosted.phones import summary
    status=dict(revision=5,owner=True,scheduleBreaks=True)
    record=dict(child="Demo",confirmed=True,last=1000,status=status)
    home=dict(revision=5,devices={"demo":record})
    def supported(now=1000):
        return summary(home,now)["demo"]["scheduleBreaks"]
    assert supported() is True
    assert not supported(999) and not supported(1900)
    record["rollbackDetected"]=True
    assert not supported()
    record["rollbackDetected"]=False
    status["revision"]=4
    assert not supported()
    status.update(revision=5,scheduleBreaks=1)
    assert not supported()
    del status["scheduleBreaks"]
    assert not supported()


def test_schedule_decision_is_scoped_and_revocable(tmp_path):
    db=tmp_path/"schedule.sqlite"
    initialize(db)
    now=int(time.time())
    phrase=secrets.token_urlsafe(24)
    state,owner=dispatch(db,"",dict(op="register",name="primary",phrase=phrase),now)
    def call(op,session=owner,**args):
        command=dict(op=op,period=state["plan"]["id"],revision=state["revision"])
        return dispatch(db,session,{**command,**args},now,["https://example.org"])[0]

    def join(role):
        code=call("invite",name=role,role=role)["invitation"]
        return dispatch(db,"",dict(op="join",name=role,phrase=phrase,code=code),now)[1]

    viewer,parent=join("viewer"),join("parent")
    state=call("child",name="Demo",profile="Young Kids")
    assert state["rules"]["Demo"]["scheduleRequest"]["enabled"] is False
    for rule in ({"minutes":61},{"enabled":1},{"permanent":True},{"expires":0}):
        with pytest.raises(ValueError):
            call("rules",child="Demo",changes=dict(requests=dict(schedule=rule)))
    with pytest.raises(ValueError):
        call("rules",child="Demo",changes=dict(requests=dict(app=dict(enabled=True))))
    changes=dict(requests=dict(schedule=dict(enabled=True,minutes=12,expires=10,cooldown=1)),
                 breaks=[dict(days=[1,2],start="16:00",end="17:00")])
    state=call("rules",parent,child="Demo",changes=changes)
    def pair():
        with patch("segno.make") as encoder:
            call("pair",child="Demo")
            ticket=json.loads(encoder.call_args.args[0])["ticket"]
        phone=(secrets.token_hex(16),secrets.token_hex(32))
        code=sync(db,*phone,dict(ticket=ticket),now)["confirmation"]
        call("confirm",device=phone[0],confirmation=code)
        return phone
    phone=pair()
    second=pair()
    def ask(device,scope):
        rid=secrets.token_hex(16)
        body=dict(request=rid,kind="schedule",scope=scope,addressBook=True,
                  status=dict(scheduleExceptions=True,revision=state["revision"]))
        result=sync(db,*device,body,now)
        assert result["decision"]["state"]=="pending"
        row=call("read",owner)["scheduleRequests"][rid]
        assert row["scope"]==scope and row["minutes"]==12
        return dict(request=rid,**row,approve=True),result["contactStamp"]

    decision,stamp=ask(phone,"break:0")
    assert not call("read",viewer)["scheduleRequests"]
    with pytest.raises(ValueError):
        call("scheduleDecision",viewer,**decision)
    for change in (dict(device=second[0]),dict(child="Other"),dict(scope="early"),dict(minutes=True),
                   dict(minutes=13),dict(revision=0),dict(until=decision["until"]+1),dict(approve=1)):
        with pytest.raises(ValueError):
            call("scheduleDecision",parent,**{**decision,**change})
    with patch("hosted.phones.time.time",return_value=decision["until"]):
        assert not call("read")["scheduleRequests"]
        with pytest.raises(ValueError):
            call("scheduleDecision",parent,**decision)
    assert not sync(db,*phone,dict(contactWait=stamp),now)["changed"]
    approved=call("scheduleDecision",parent,**dict(decision,minutes=3))
    assert approved["scheduleRequests"][decision["request"]]["state"]=="approved"
    assert not approved["unlockApprovals"]
    assert sync(db,*phone,dict(contactWait=stamp),now)["changed"]
    grant=sync(db,*phone,{},now)["scheduleGrant"]
    assert grant["minutes"]==3 and grant["scope"]=="break:0"
    assert "scheduleGrant" not in sync(db,*second,{},now)
    with pytest.raises(ValueError):
        call("scheduleDecision",**decision)
    call("remove",name="parent")
    assert call("read",parent)["signedOut"]
    assert "scheduleGrant" not in sync(db,*phone,{},now)
    decline,_=ask(second,"late")
    call("scheduleDecision",**dict(decline,approve=False))
    assert not call("read")["scheduleRequests"]
    assert "scheduleGrant" not in sync(db,*second,{},now)
    again,_=ask(phone,"early")
    call("scheduleDecision",**again)
    state=call("rules",child="Demo",changes={"end":"19:15"})
    assert not state["scheduleRequests"] and "scheduleGrant" not in sync(db,*phone,{},now)


def test_preferences_and_pairing_ux_helpers(tmp_path):
    db=tmp_path/"prefs.sqlite"
    initialize(db)
    now=int(time.time())
    phrase=secrets.token_urlsafe(24)
    state,owner=dispatch(db,"",dict(op="register",name="primary",phrase=phrase),now)
    def call(op,**args):
        nonlocal state
        state,_=dispatch(db,owner,dict(op=op,period=state["plan"]["id"],revision=state["revision"],**args),now,["https://example.org"])
        return state
    assert state["timeFormat"]=="12h" and state["timezone"]==""
    call("preferences",timezone="America/Los_Angeles",timeFormat="24h",country="US")
    assert state["timezone"]=="America/Los_Angeles" and state["timeFormat"]=="24h" and state["contactCountry"]=="US"
    with pytest.raises(ValueError):
        call("preferences",timeFormat="99h")
    with pytest.raises(ValueError):
        call("preferences",timezone="../bad")
    call("parentContact",parent="primary",name="  Alex   Rivera  ",number="+1"+"2025550101",
         email="Alex@"+"example.org".upper(),address="  123   Maple St  ")
    card=state["familyCards"]["parent:primary"]
    assert card["name"]=="Alex Rivera" and card["email"]=="Alex@example.org" and card["address"]=="123 Maple St"
    call("child",name="Demo",profile="Young Kids")
    with patch("segno.make") as encoder:
        call("pair",child="Demo")
        ticket=json.loads(encoder.call_args.args[0])["ticket"]
    assert now+175 <= state["action"]["expiresAt"] <= now+190
    phone=(secrets.token_hex(16),secrets.token_hex(32))
    code=sync(db,*phone,dict(ticket=ticket),now)["confirmation"]
    spaced=code[:4]+" "+code[4:]
    call("read")
    call("confirm",device=phone[0],confirmation=spaced)
    assert state["action"]["ok"] is True
    assert state["phones"][phone[0]]["confirmed"] is True


def test_normalize_address_us_ca_and_international():
    from hosted.family import normalize_address
    assert normalize_address("  123  north  maple  street ,  seattle ,  wa  98101  ") == "123 N maple St, seattle, WA 98101"
    assert normalize_address("456 Oak Avenue, Apartment 3B, Bellevue, Washington 98004") == "456 Oak Ave, Apt 3B, Bellevue, WA 98004"
    assert normalize_address("789 Pine Drive Northeast, Suite 12, Portland, or 97201-1234") == "789 Pine Dr NE, Ste 12, Portland, OR 97201-1234"
    assert normalize_address("100 Queen Road, Boulevard Plaza, Lane Ct, Toronto, ON a1a1a1") == "100 Queen Rd, Boulevard Plaza, Lane Ct, Toronto, ON A1A 1A1"
    assert normalize_address("50 Main Parkway West, West Hollywood, ca 90069") == "50 Main Pkwy W, West Hollywood, CA 90069"
    assert normalize_address("200 River Court") == "200 River Ct"
    assert normalize_address("300 Elm Place") == "300 Elm Pl"
    assert normalize_address("14 Rue de Rivoli, 75004 Paris, France") == "14 Rue de Rivoli, 75004 Paris, France"
    assert normalize_address("Unter den Linden 77, 10117 Berlin, Germany") == "Unter den Linden 77, 10117 Berlin, Germany"
    assert normalize_address("1-1-2 Oshiage, Sumida City, Tokyo 131-0045") == "1-1-2 Oshiage, Sumida City, Tokyo 131-0045"


def test_invite_with_optional_contact_details_and_revoke(tmp_path):
    db = tmp_path / "invite_contact.sqlite"
    initialize(db)
    now = int(time.time())
    phrase = secrets.token_urlsafe(24)
    state, owner = dispatch(db, "", dict(op="register", name="owner", phrase=phrase), now)

    def call(op, **args):
        nonlocal state
        state, _ = dispatch(db, owner, dict(op=op, period=state["plan"]["id"], revision=state["revision"], **args), now)
        return state

    # Username-only invite does NOT create an empty parent:* card.
    call("invite", name="plainparent", role="parent")
    assert "parent:plainparent" not in state["familyCards"]

    # Invite with fullName + number pre-populates familyCards["parent:<target>"] and family directory.
    number = "+1" + "206" + "5550142"
    call("invite", name="coparent", role="parent", fullName="  Jordan   Rivera ", number=number, suggestedCountry="US")
    assert "parent:coparent" in state["familyCards"]
    card = state["familyCards"]["parent:coparent"]
    assert card["name"] == "Jordan Rivera" and card["number"] == number
    assert state["contactCountry"] == "US"
    assert any(c["number"] == number for c in state["contacts"])

    # Viewer invite ignores contact details and creates no parent:* card.
    viewer_number = "+1" + "206" + "5550199"
    call("invite", name="watcher", role="viewer", fullName="Watcher Person", number=viewer_number)
    assert "parent:watcher" not in state["familyCards"]
    assert all(c["number"] != viewer_number for c in state["contacts"])

    # Revoking the pending invite cleans up the pre-saved parent:* card and phone number.
    call("remove", name="coparent")
    assert "parent:coparent" not in state["familyCards"]
    assert all(c["number"] != number for c in state["contacts"])
    assert all(m[0] != "coparent" for m in state["members"])


def test_installed_apps_sync_and_parent_app_rule(tmp_path):
    db = tmp_path / "installed_apps.sqlite"
    initialize(db)
    now = int(time.time())
    state, key = dispatch(db, "", dict(op="register", name="ownerapps",
                                       phrase=secrets.token_urlsafe(24)), now)

    def admin(op, **fields):
        nonlocal state
        state, _ = dispatch(db, key, dict(op=op, period=state["plan"]["id"], revision=state["revision"],
                                          **fields), now, ["https://example.org"])
        return state

    admin("child", name="Olive", profile="Older Kids")
    with patch("segno.make") as encode:
        admin("pair", child="Olive")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    device, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, device, proof, dict(ticket=ticket), now)
    admin("confirm", device=device, confirmation=pending["confirmation"])

    # Sync installedApps with disallowed entries (app store, kidsphone, invalid key/label)
    inventory = {
        "org.example.cardbox": "  CardBox   Demo ",
        "org.example.reader": "Reader",
        "com.android.vending": "Play Store",
        "org.kidsphone.agent": "Kids Phone Agent",
        "not a pkg": "Bad",
        "org.example.badlabel": "Bad\n\x00Label",
    }
    sync(db, device, proof, dict(
        status={"revision": state["revision"], "parent": False},
        installedApps=inventory,
    ), now)
    state = admin("read")
    assert state["installedApps"]["Olive"] == {
        "org.example.cardbox": "CardBox Demo",
        "org.example.reader": "Reader",
    }
    assert state["phones"][device]["installedApps"] == {
        "org.example.cardbox": "CardBox Demo",
        "org.example.reader": "Reader",
    }

    # parentAppRule rejected when not in parent mode
    with pytest.raises(ValueError):
        sync(db, device, proof, dict(
            status={"revision": state["revision"], "parent": False},
            parentAppRule={"package": "org.example.cardbox", "mode": "allow"},
        ), now)

    # parentAppRule rejected when revision is stale
    with pytest.raises(ValueError):
        sync(db, device, proof, dict(
            status={"revision": state["revision"] - 1, "parent": True},
            parentAppRule={"package": "org.example.cardbox", "mode": "allow"},
        ), now)

    # parentAppRule rejected for app stores
    with pytest.raises(ValueError):
        sync(db, device, proof, dict(
            status={"revision": state["revision"], "parent": True},
            parentAppRule={"package": "com.android.vending", "mode": "allow"},
        ), now)

    # parentAppRule allow succeeds in parent mode and increments revision
    prev_rev = state["revision"]
    reply = sync(db, device, proof, dict(
        status={"revision": prev_rev, "parent": True},
        parentAppRule={"package": "org.example.cardbox", "mode": "allow"},
    ), now)
    assert reply["policy"]["revision"] == prev_rev + 1
    assert reply["policy"]["apps"]["org.example.cardbox"] == "allow"
    state = admin("read")
    assert state["rules"]["Olive"]["apps"]["org.example.cardbox"] == "allow"

    # parentAppRule remove removes the rule and increments revision
    prev_rev = state["revision"]
    reply = sync(db, device, proof, dict(
        status={"revision": prev_rev, "parent": True},
        parentAppRule={"package": "org.example.cardbox", "mode": "remove"},
    ), now)
    assert reply["policy"]["revision"] == prev_rev + 1
    assert "org.example.cardbox" not in reply["policy"]["apps"]
    state = admin("read")
    assert "org.example.cardbox" not in state["rules"]["Olive"]["apps"]


def test_unified_pending_requests_and_decision(tmp_path):
    db = tmp_path / "requests.sqlite"
    initialize(db)
    now = int(time.time())
    state, key = dispatch(db, "", dict(op="register", name="ownerreq",
                                       phrase=secrets.token_urlsafe(24)), now)

    def admin(op, **fields):
        nonlocal state
        state, _ = dispatch(db, key, dict(op=op, period=state["plan"]["id"], revision=state["revision"],
                                          **fields), now, ["https://example.org"])
        return state

    admin("child", name="Sam", profile="Older Kids")
    admin("rules", child="Sam", changes=dict(apps={"org.example.reader": "ask"}))
    with patch("segno.make") as encode:
        admin("pair", child="Sam")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    device, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, device, proof, dict(ticket=ticket), now)
    admin("confirm", device=device, confirmation=pending["confirmation"])

    # Child submits a time request and phone reports current revision.
    time_rid = secrets.token_hex(16)
    sync(db, device, proof, dict(
        status={"revision": state["revision"], "parent": False, "timeReward": False},
        request=time_rid, kind="time",
    ), now)
    state = admin("read")
    assert time_rid in state["pendingRequests"]
    req = state["pendingRequests"][time_rid]
    assert req["kind"] == "time" and req["state"] == "pending" and req["child"] == "Sam"

    # Approve time request via unified requestDecision op.
    state = admin("requestDecision", request=time_rid, child="Sam", device=device,
                  kind="time", until=req["until"],
                  approve=True, minutes=min(10, req["minutes"]))
    assert state["pendingRequests"][time_rid]["state"] == "approved"

    # Child submits an app request and parent declines via requestDecision.
    app_rid = secrets.token_hex(16)
    sync(db, device, proof, dict(
        status={"revision": state["revision"], "parent": False, "appRequests": True},
        request=app_rid, kind="app", package="org.example.reader",
    ), now)
    state = admin("read")
    assert app_rid in state["pendingRequests"]
    app_req = state["pendingRequests"][app_rid]
    assert app_req["kind"] == "app" and app_req["package"] == "org.example.reader"
    state = admin("requestDecision", request=app_rid, child="Sam", device=device,
                  kind="app", until=app_req["until"],
                  approve=False)
    assert app_rid not in state["pendingRequests"]


def test_cancelled_subscription_releases_kiosk(tmp_path):
    db = tmp_path / "cancel_release.sqlite"
    initialize(db)
    now = int(time.time())
    state, key = dispatch(db, "", dict(op="register", name="cancelhome",
                                       phrase=secrets.token_urlsafe(24)), now)

    def admin(op, at=now, **fields):
        return dispatch(db, key, dict(op=op, period=state["plan"]["id"],
                                      revision=state["revision"], **fields),
                        at, ["https://example.org"])[0]

    state = admin("child", name="Alex", profile="Older Kids")
    with patch("segno.make") as encode:
        admin("pair", child="Alex")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    device, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, device, proof, dict(ticket=ticket), now)
    state = admin("confirm", device=device, confirmation=pending["confirmation"])

    # Prepare a fresh ticket before cancelling to verify new pairing is blocked after cancel.
    with patch("segno.make") as encode:
        admin("pair", child="Alex")
        new_ticket = json.loads(encode.call_args.args[0])["ticket"]

    # Expired trial also releases kiosk on authenticated device sync.
    expired_at = state["plan"]["end"]
    expired_reply = sync(db, device, proof, {}, expired_at)
    assert expired_reply == {"subscriptionEnded": True, "releaseKiosk": True, "reason": "expired"}

    # Cancel active plan and verify release directive + auth check + blocked new pairing.
    state = admin("cancel", quote=0)
    assert state["plan"]["cancelled"] is not None
    reply = sync(db, device, proof, {}, now)
    assert reply == {"subscriptionEnded": True, "releaseKiosk": True, "reason": "cancelled"}
    with pytest.raises(ValueError):
        sync(db, device, secrets.token_hex(32), {}, now)
    with pytest.raises(ValueError):
        sync(db, secrets.token_hex(16), secrets.token_hex(32), dict(ticket=new_ticket), now)


def test_play_store_quarantine_and_audit_log(tmp_path):
    db = tmp_path / "quarantine_audit.sqlite"
    initialize(db)
    now = int(time.time())
    state, key = dispatch(db, "", dict(op="register", name="qhome",
                                       phrase=secrets.token_urlsafe(24)), now)

    def admin(op, **fields):
        return dispatch(db, key, dict(op=op, period=state["plan"]["id"],
                                      revision=state["revision"], **fields),
                        now, ["https://example.org"])[0]

    state = admin("child", name="Maya", profile="Older Kids")
    with patch("segno.make") as encode:
        admin("pair", child="Maya")
        ticket = json.loads(encode.call_args.args[0])["ticket"]
    device, proof = secrets.token_hex(16), secrets.token_hex(32)
    pending = sync(db, device, proof, dict(ticket=ticket), now)
    state = admin("confirm", device=device, confirmation=pending["confirmation"])

    # Enable Play Store Auto-Quarantine for Maya.
    state = admin("rules", child="Maya", changes={"playStoreMode": "quarantine"})
    assert state["rules"]["Maya"]["playStoreMode"] == "quarantine"
    reply = sync(db, device, proof, dict(
        status={"revision": state["revision"], "owner": True, "parent": False},
        quarantinedApps={"com.example.game": "Fun Game", "com.example.chat": "Chat App"},
        auditEvents=[
            {"id": "ev-0001", "at": now, "event": "offline_unlock_success", "detail": "Recovery PIN used", "lat": 47.6062, "lon": -122.3321},
            {"id": "ev-0002", "at": now + 1, "event": "app_quarantined", "detail": "com.example.game"},
            {"id": "bad-ev", "at": now, "event": "unknown_event", "detail": "ignored"},
        ],
    ), now)
    assert reply["policy"]["playStoreMode"] == "quarantine"
    assert reply["ackedAuditIds"] == ["ev-0001", "ev-0002"]

    state = admin("read")
    assert state["phones"][device]["quarantinedApps"] == {"com.example.game": "Fun Game", "com.example.chat": "Chat App"}
    assert f"q:{device}:com.example.game" in state["pendingRequests"]
    assert len(state["auditLog"]) == 2
    assert state["auditLog"][0]["lat"] == 47.606

    # Approve Fun Game and request uninstall of Chat App.
    state = admin("quarantineDecision", child="Maya", device=device, package="com.example.game", decision="approve")
    assert state["rules"]["Maya"]["apps"]["com.example.game"] == "allow"
    assert "com.example.game" not in state["phones"][device]["quarantinedApps"]

    state = admin("quarantineDecision", child="Maya", device=device, package="com.example.chat", decision="uninstall")
    next_reply = sync(db, device, proof, {}, now)
    assert next_reply["uninstallPackages"] == ["com.example.chat"]
    assert "uninstallPackages" not in sync(db, device, proof, {}, now)

