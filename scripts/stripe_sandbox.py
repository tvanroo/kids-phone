"""Manual isolated Stripe sandbox acceptance. Never print identifiers or API responses."""
import os
import secrets
import sys
import time
from tempfile import TemporaryDirectory
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from hosted.sandbox import Sandbox, ProviderError
from hosted.service import ANNUAL
from hosted.jobs import enqueue, reconcile


def run():
    client = Sandbox(os.environ.pop("STRIPE_TEST_RUNTIME_API_KEY",""))
    call = client.call
    attempt = secrets.token_hex(16)
    blocked = None
    try:
        checkout = client.checkout("https://example.org",attempt)
        try:
            assert checkout["livemode"] is False and checkout["amount_total"]==ANNUAL
            assert client.checkout("https://example.org",attempt)["id"]==checkout["id"]
            print("PASS test-only annual checkout and replay")
        finally:
            call("POST","checkout/sessions/"+checkout["id"]+"/expire")
    except ProviderError as error:
        blocked = error
        print("Checkout unavailable. Testing direct annual subscription independently.")

    clock = product = None
    try:
        clock = call("POST","test_helpers/test_clocks",{"frozen_time":int(time.time())})
        customer = call("POST","customers",{"test_clock":clock["id"],"payment_method":"pm_card_visa",
                        "invoice_settings[default_payment_method]":"pm_card_visa"})
        product = call("POST","products",{"name":"Kids Phone synthetic annual test"})
        sub = call("POST","subscriptions",{"customer":customer["id"],"metadata[stage_attempt]":attempt,
                   "items[0][price_data][product]":product["id"],"items[0][price_data][unit_amount]":ANNUAL,
                   "items[0][price_data][currency]":"usd","items[0][price_data][recurring][interval]":"year",
                   "payment_behavior":"error_if_incomplete"},once="annual-"+attempt)
        midpoint = (sub["current_period_start"]+sub["current_period_end"])//2
        path = "test_helpers/test_clocks/"+clock["id"]
        call("POST",path+"/advance",{"frozen_time":midpoint})
        for _ in range(40):
            if call("GET",path)["status"]=="ready":
                break
            time.sleep(1)
        else:
            raise ProviderError("Clock not ready")
        with TemporaryDirectory() as work:
            db = Path(work)/"queue.sqlite"
            enqueue(db,sub["id"],attempt,midpoint)
            if reconcile(db,client):
                raise ProviderError("Sandbox cancellation or refund requires reconciliation")
        invoice = call("GET","invoices/"+sub["latest_invoice"])
        assert call("GET","charges/"+invoice["charge"])["amount_refunded"]==1000
        assert client.settle(sub["id"],attempt,midpoint)==0
        assert call("GET","subscriptions/"+sub["id"])["status"]=="canceled"
        print("PASS annual sandbox subscription, midpoint refund and duplicate suppression")
    finally:
        try:
            if clock:
                call("DELETE","test_helpers/test_clocks/"+clock["id"])
        finally:
            if product:
                call("POST","products/"+product["id"],{"active":"false"})

    if blocked:
        raise blocked


if __name__=="__main__":
    try:
        run()
    except ProviderError as error:
        sys.exit("Sandbox check stopped: "+" ".join(map(str,error.args)))
    except Exception as error:
        sys.exit("Sandbox check stopped: "+type(error).__name__)
