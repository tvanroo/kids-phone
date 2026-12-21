from secrets import token_hex

import pytest

from hosted.jobs import enqueue, reconcile
from hosted.sandbox import Sandbox, ProviderError
from hosted.service import ANNUAL, DAY


class Fixture(Sandbox):
    def __init__(self):
        self.attempt = token_hex(16)
        self.state = "active"
        self.credited = 0
        self.confirmed = False
        self.refunds = []

    def call(self,method,path,fields=None,*,once=None):
        if path=="subscriptions/sub_demo":
            if method=="DELETE":
                assert fields==dict(invoice_now="false",prorate="false")
                self.state = "canceled"
            price = dict(currency="usd",unit_amount=ANNUAL,recurring=dict(interval="year",interval_count=1))
            return dict(items={"data":[dict(price=price,quantity=1)]},status=self.state,livemode=False,
                        current_period_start=0,current_period_end=365*DAY,customer="sample",
                        metadata={"stage_attempt":self.attempt},latest_invoice="annual")
        if path=="invoices/annual":
            return dict(subscription="sub_demo",status="paid",amount_paid=ANNUAL,charge="payment",
                        currency="usd",billing_reason="subscription_create",id="annual")
        if path=="charges/payment":
            return dict(paid=True,customer="sample",amount=ANNUAL,currency="usd",disputed=False,
                        id="payment",amount_refunded=self.credited)
        assert path=="refunds"
        if method=="GET":
            return dict(has_more=False,data=[dict(amount=self.credited,status="succeeded" if self.confirmed else "pending")])
        assert self.state=="canceled"
        self.refunds.append(once)
        self.credited += fields["amount"]
        raise TimeoutError("Simulated lost response after acceptance")


def test_reconcile_lost_response_and_duplicate_cancellation(tmp_path):
    client = Fixture()
    db = tmp_path/"queue.sqlite"
    enqueue(db,"sub_demo",client.attempt,365*DAY//2)
    enqueue(db,"sub_demo",client.attempt,364*DAY)
    assert reconcile(db,client)==1
    assert client.credited==1000
    assert reconcile(db,client)==1
    client.confirmed = True
    assert reconcile(db,client)==0
    assert client.refunds==["refund-annual"]
    with pytest.raises(ValueError):
        enqueue(db,"sub_demo",token_hex(16),0)


def test_deny_cross_binding_and_live_configuration():
    client = Fixture()
    with pytest.raises(ProviderError):
        client.settle("sub_demo",token_hex(16),100)
    assert client.state=="active"
    with pytest.raises(ProviderError):
        Sandbox("unsupported")
