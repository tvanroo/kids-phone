from copy import deepcopy
import pytest
from custom_components.kids_phone.policy import initial
from hosted.studio import change,compile_child,active,defaults,validate


def test_period_precedence_and_privacy():
    home=initial("owner")
    home["children"]={n:dict(profile="Young Kids",overrides={},numbers=[]) for n in ["A","B"]}
    def period(name,start,end,priority,days):
        change(home,dict(op="period",item=dict(name=name,start=start,end=end,priority=priority,days=days)))
    period("Night","20:00","07:00",1,[7])
    period("Morning","06:00","09:00",2,[1])
    night,morning=home["studio"]["periods"]
    rows={"everyday":{"contacts":"0","messages":"0"},night:{"messages":"2"},morning:{"contacts":"1"}}
    change(home,dict(op="assign",child="A",rows=rows))
    plan=compile_child(home,"A")
    assert compile_child(home,"B") is None
    assert "2" not in plan["policies"]["contacts"]
    for day,clock,expected in [(7,"19:59",None),(7,"20:00",night),(1,"05:59",night),
                               (1,"06:00",morning),(1,"09:00",None),(2,"05:00",None)]:
        assert (active(plan["periods"],day,clock) or {}).get("id")==expected
    with pytest.raises(ValueError):
        period("Duplicate","20:00","21:00",1,[1])
    with pytest.raises(ValueError):
        change(home,dict(op="policy",kind="messages",id="0",remove=True))
    with pytest.raises(ValueError):
        change(home,dict(op="assign",child="A",rows={"everyday":{"messages":["0","1"]}}))
    change(home,dict(op="period",id=night,remove=True))
    assert night not in compile_child(home,"A")["rows"]


def test_validation():
    for kind,value in (("settings",["admin"]),("background",["org.kidsphone.agent"]),
                       ("calendars",{"Work":["write","false"]}),("contacts",["unknown"])):
        plan=deepcopy(defaults())
        plan["policies"][kind]["0"]["value"]=value
        with pytest.raises(ValueError):
            validate(plan,initial("owner"))


def test_canonical_listing(monkeypatch):
    import io
    from email.message import Message
    from hosted import catalog
    class Client:
        def open(self,url,timeout):
            response=io.BytesIO(b'<link rel="canonical" href="https://play.google.com/store/apps/details?id=org.example.app"><meta property="og:title" content="Sample - Apps on Google Play">')
            response.status=200
            response.headers=Message()
            response.headers["Content-Type"]="text/html"
            return response
    monkeypatch.setattr(catalog.urllib.request,"build_opener",lambda *args:Client())
    assert catalog.verify("org.example.app")=="Sample"
    for value in ["org.example.other","https://example.org","org.example.app?extra"]:
        with pytest.raises(ValueError):
            catalog.verify(value)
