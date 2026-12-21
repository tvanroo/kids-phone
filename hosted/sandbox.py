"""Stripe test-mode adapter. No production key path or browser-supplied prices."""
import http.client
import json
import re
from urllib.parse import urlencode

from .service import ANNUAL, refund


class ProviderError(Exception):
    pass


class Sandbox:
    def __init__(self, credential):
        if not credential.startswith(("rk_test_", "sk_test_")):
            raise ProviderError("Stripe test mode required")
        self._credential = credential

    def call(self, method, path, fields=None, *, once=None):
        if not re.fullmatch("[A-Za-z0-9_/]+",path) or method not in ("POST","GET","DELETE"):
            raise ProviderError("Invalid operation")
        headers = {"Authorization":"Bearer "+self._credential, "Stripe-Version":"2024-06-20",
                   "Content-Type":"application/x-www-form-urlencoded"}
        if once:
            headers["Idempotency-Key"] = once
        conn = http.client.HTTPSConnection("api.stripe.com", timeout=20)
        try:
            body = urlencode(fields or {})
            if method=="GET" and body:
                path += "?"+body
                body = None
            conn.request(method, "/v1/"+path, body,headers)
            response = conn.getresponse()
            result = json.loads(response.read())
            if not 200 <= response.status < 300 or result.get("livemode") is True:
                error = result.get("error",{})
                cause = [error.get(k) for k in ("type","code","param")]
                raise ProviderError(method, path.split("/")[0].split("?")[0], response.status,
                                    *(v for v in cause if v and re.fullmatch(r"[a-z0-9_\[\]]{1,70}",v)))
            return result
        finally:
            conn.close()

    def checkout(self, origin, attempt):
        if not re.fullmatch("[0-9a-f]{32}",attempt) or origin != "https://example.org":
            raise ProviderError("Only the isolated checkout fixture is supported")
        return self.call("POST","checkout/sessions",{
            "mode":"subscription","payment_method_types[0]":"card","success_url":origin+"/complete","cancel_url":origin+"/cancel",
            "line_items[0][quantity]":1,
            "line_items[0][price_data][currency]":"usd",
            "line_items[0][price_data][unit_amount]":ANNUAL,
            "line_items[0][price_data][product_data][name]":"Kids Phone staging household",
            "line_items[0][price_data][recurring][interval]":"year",
            "subscription_data[metadata][stage_attempt]":attempt,
        },once="checkout-"+attempt)

    def settle(self, subscription, attempt, cancelled_at):
        """Reconcile a retry from the same persisted cancellation timestamp."""
        if not re.fullmatch(r"sub_[A-Za-z0-9]+",subscription) or not re.fullmatch("[0-9a-f]{32}",attempt):
            raise ProviderError("Invalid subscription reference")
        path = "subscriptions/"+subscription
        sub = self.call("GET",path)
        item, = sub["items"]["data"]
        price = item["price"]
        invoice = self.call("GET","invoices/"+sub["latest_invoice"])
        if not (sub["livemode"] is False and sub["metadata"].get("stage_attempt")==attempt
                and sub["status"] in ("active","canceled") and item["quantity"]==1
                and price["unit_amount"]==ANNUAL and price["currency"]=="usd"
                and price["recurring"]["interval"]=="year" and price["recurring"]["interval_count"]==1
                and invoice["subscription"]==subscription and invoice["status"]=="paid"
                and invoice["amount_paid"]==ANNUAL and invoice["currency"]=="usd"
                and invoice["billing_reason"] in ("subscription_create","subscription_cycle")):
            raise ProviderError("Unverified paid annual period")
        charge = self.call("GET","charges/"+invoice["charge"])
        if not (charge["paid"] and charge["customer"]==sub["customer"] and charge["amount"]==ANNUAL
                and charge["currency"]=="usd" and not charge["disputed"]):
            raise ProviderError("Unverified payment")
        if charge["amount_refunded"]:
            receipts = self.call("GET","refunds",{"charge":charge["id"],"limit":100})
            if (receipts["has_more"] or any(r["status"]!="succeeded" for r in receipts["data"])
                    or sum(r["amount"] for r in receipts["data"]) != charge["amount_refunded"]):
                raise ProviderError("Refund reconciliation required")
        amount = refund(sub["current_period_start"],sub["current_period_end"],cancelled_at,
                        invoice["billing_reason"]=="subscription_cycle",credited=charge["amount_refunded"])
        if sub["status"]!="canceled":
            stopped = self.call("DELETE",path,{"invoice_now":"false","prorate":"false"})
            if stopped["status"]!="canceled":
                raise ProviderError("Cancellation pending")
        if amount:
            receipt = self.call("POST","refunds",{"charge":charge["id"],"amount":amount},
                                once="refund-"+invoice["id"])
            if receipt["status"]!="succeeded" or receipt["amount"]!=amount:
                raise ProviderError("Refund pending")
        return amount
