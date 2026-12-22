#!/usr/bin/env python3
"""End-to-end check of a deployed shop. Needs Python 3.9+ and the AWS CLI; nothing else.

    scripts/smoke_test.py --profile my-profile           read-only checks, safe on a live shop
    scripts/smoke_test.py --profile my-profile --full    also places and fulfils test orders
    scripts/smoke_test.py --outputs infra/outputs.json   read-only checks without calling AWS

--full signs in as a temporary admin, creates a test product and delivery area, and walks two
orders through the whole workflow. Everything it creates is deleted again at the end, including
the temporary admin. While it runs (about 20 seconds) the test product is visible in the shop.
"""
import argparse
import json
import os
import re
import secrets
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
import uuid

TEST_PIN = "999999"  # not a real PIN code
TEST_PHONE = "9000000001"
failures = 0


def check(name, ok, detail=""):
    global failures
    if not ok:
        failures += 1
    print(f"  {'ok  ' if ok else 'FAIL'}  {name}" + (f"   [{detail}]" if detail and not ok else ""))
    return ok


class Aws:
    def __init__(self, profile, region):
        self.common = ["--output", "json"]
        if profile:
            self.common += ["--profile", profile]
        if region:
            self.common += ["--region", region]

    def run(self, *args, payload=None):
        """Runs an AWS CLI command. A payload goes through a private temp file, never the command line."""
        cmd = ["aws", *args, *self.common]
        path = None
        try:
            if payload is not None:
                fd, path = tempfile.mkstemp(suffix=".json")
                with os.fdopen(fd, "w") as f:
                    json.dump(payload, f)
                cmd += ["--cli-input-json", f"file://{path}"]
            result = subprocess.run(cmd, capture_output=True, text=True)
        finally:
            if path:
                os.remove(path)
        if result.returncode:
            raise SystemExit(f"aws {' '.join(args[:2])} failed: {result.stderr.strip()}")
        return json.loads(result.stdout) if result.stdout.strip() else None


class Site:
    def __init__(self, base):
        self.base = base.rstrip("/")

    def call(self, method, path, body=None, token=None, headers=None):
        """Returns (status, parsed JSON or text, response headers)."""
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(self.base + path, data=data, method=method)
        if data is not None:
            request.add_header("Content-Type", "application/json")
        if token:
            request.add_header("Authorization", f"Bearer {token}")
        for name, value in (headers or {}).items():
            request.add_header(name, value)
        try:
            with urllib.request.urlopen(request, timeout=30) as response:
                status, raw, response_headers = response.status, response.read(), response.headers
        except urllib.error.HTTPError as e:
            status, raw, response_headers = e.code, e.read(), e.headers
        if "json" in (response_headers.get("Content-Type") or ""):
            return status, json.loads(raw or b"null"), response_headers
        return status, raw, response_headers


def read_only_checks(site, outputs):
    print("Website")
    status, page, headers = site.call("GET", "/")
    page = page.decode() if isinstance(page, bytes) else ""
    check("home page loads", status == 200 and '<div id="app">' in page, status)
    check("home page is re-checked on every visit", headers.get("Cache-Control") == "no-cache", headers.get("Cache-Control"))
    check("security headers are sent", headers.get("X-Content-Type-Options") == "nosniff" and headers.get("Strict-Transport-Security"))
    script = re.search(r'/assets/[^"]+\.js', page)
    if check("page references its script", bool(script)):
        status, _, headers = site.call("GET", script.group(0), headers={"Accept-Encoding": "gzip"})
        check("script loads", status == 200 and "javascript" in headers.get("Content-Type", ""), status)
        check("script is compressed", headers.get("Content-Encoding") == "gzip", headers.get("Content-Encoding"))
        check("script may be cached for a year", "immutable" in headers.get("Cache-Control", ""), headers.get("Cache-Control"))
    status, config, _ = site.call("GET", "/config.json")
    check("sign-in settings match the stack", status == 200 and config.get("userPoolClientId") == outputs["UserPoolClientId"], config)
    check("missing file is 404", site.call("GET", "/assets/nope.js")[0] == 404)
    check("unknown page opens the app", site.call("GET", "/some/page")[0] == 200)

    print("Public API")
    status, body, _ = site.call("GET", "/api/health")
    check("health", status == 200 and body == {"ok": True}, (status, body))
    status, body, headers = site.call("GET", "/api/products")
    products = body.get("items", []) if status == 200 else []
    check("catalog lists products", len(products) > 0, status)
    check("prices are whole paise", all(isinstance(p["price"], int) and p["price"] > 0 for p in products))
    check("hidden products are not listed", all(p["active"] for p in products))
    check("API answers are never cached", headers.get("Cache-Control") == "no-store", headers.get("Cache-Control"))
    check("bad PIN code is rejected", site.call("GET", "/api/serviceability/abc")[0] == 400)
    check("unknown address is 404", site.call("GET", "/api/nope")[0] == 404)
    check("wrong method is 405", site.call("DELETE", "/api/products")[0] == 405)
    check("empty cart is rejected", site.call("POST", "/api/checkout/quote", {"pin": "560001", "items": []})[0] == 400)
    check("malformed body is rejected", site.call("POST", "/api/checkout/quote", {"pin": "560001", "items": [{"productId": "x", "qty": "2"}]})[0] == 400)

    print("Admin API is locked")
    check("no token is 401", site.call("GET", "/api/admin/orders")[0] == 401)
    check("made-up token is 401", site.call("GET", "/api/admin/orders", token="not.a.token")[0] == 401)
    check("admin writes need a token", site.call("PUT", f"/api/admin/pins/{TEST_PIN}", {"deliveryFee": 0, "eta": "x"})[0] == 401)


def full_checks(site, aws, outputs):
    pool, client, table = outputs["UserPoolId"], outputs["UserPoolClientId"], outputs["TableName"]
    email = f"smoke-test-{secrets.token_hex(4)}@example.com"
    password = "Aa1" + secrets.token_urlsafe(18)
    created = {"orders": [], "keys": [], "product": None}

    print("Temporary admin")
    aws.run("cognito-idp", "admin-create-user", payload={
        "UserPoolId": pool, "Username": email, "MessageAction": "SUPPRESS",
        "UserAttributes": [{"Name": "email", "Value": email}, {"Name": "email_verified", "Value": "true"}]})
    try:
        aws.run("cognito-idp", "admin-set-user-password", payload={"UserPoolId": pool, "Username": email, "Password": password, "Permanent": True})
        auth = aws.run("cognito-idp", "initiate-auth", payload={
            "AuthFlow": "USER_PASSWORD_AUTH", "ClientId": client, "AuthParameters": {"USERNAME": email, "PASSWORD": password}})
        token = auth["AuthenticationResult"]["IdToken"]

        def admin(method, path, body=None):
            status, data, _ = site.call(method, f"/api/admin{path}", body, token=token)
            return status, data

        def public(method, path, body=None):
            status, data, _ = site.call(method, f"/api{path}", body)
            return status, data

        check("signed-in admin can list orders", admin("GET", "/orders")[0] == 200)

        print("Catalog and delivery areas")
        status, area = admin("PUT", f"/pins/{TEST_PIN}", {"deliveryFee": 2500, "eta": "Smoke test window", "active": True})
        check("admin adds a delivery area", status == 200 and area["id"] == TEST_PIN, (status, area))
        details = {"sku": "SMOKE-1", "title": "Smoke test item", "category": "Smoke test", "unit": "1 pc", "price": 1250, "stock": 3, "active": True}
        status, product = admin("POST", "/products", details)
        check("admin adds a product", status == 201 and product.get("id"), (status, product))
        pid = created["product"] = product["id"]
        check("fractional price is rejected", admin("POST", "/products", {**details, "price": 12.5})[0] == 400)
        check("missing name is rejected", admin("POST", "/products", {**details, "title": ""})[0] == 400)
        check("product shows in the shop", any(p["id"] == pid for p in public("GET", "/products")[1]["items"]))

        print("Checkout")
        cart = [{"productId": pid, "qty": 2}]
        status, quote = public("POST", "/checkout/quote", {"pin": TEST_PIN, "items": cart})
        check("quote adds items and delivery", status == 200 and quote["ok"] and (quote["subtotal"], quote["deliveryFee"], quote["total"]) == (2500, 2500, 5000), quote)
        status, quote = public("POST", "/checkout/quote", {"pin": "111111", "items": cart})
        check("unserved PIN code is not ok", status == 200 and not quote["serviceable"] and not quote["ok"], quote)
        status, quote = public("POST", "/checkout/quote", {"pin": TEST_PIN, "items": [{"productId": pid, "qty": 5}]})
        check("short stock is reported with what is left", status == 200 and not quote["ok"] and quote["problems"][0]["available"] == 3, quote)

        customer = {"name": "Smoke Test", "phone": TEST_PHONE, "address": "1 Test Street, Testville", "pin": TEST_PIN}
        key = str(uuid.uuid4())
        created["keys"].append(key)
        order_body = {"idempotencyKey": key, "paymentMethod": "COD", "customer": customer, "items": cart}
        status, order = public("POST", "/orders", order_body)
        check("order is placed", status == 201 and order["status"] == "PLACED" and order["total"] == 5000 and order["paymentStatus"] == "PENDING", (status, order))
        oid = order["id"]
        created["orders"].append(oid)
        status, again = public("POST", "/orders", order_body)
        check("same request twice gives the same order", status == 200 and again["id"] == oid, (status, again.get("id")))

        def stock():
            return next(p["stock"] for p in admin("GET", "/products")[1]["items"] if p["id"] == pid)

        check("stock went down once, not twice", stock() == 1, stock())
        key2 = str(uuid.uuid4())
        created["keys"].append(key2)
        status, refused = public("POST", "/orders", {**order_body, "idempotencyKey": key2})
        check("cannot order more than is left", status == 409 and refused.get("problems"), (status, refused))
        check("stock unchanged after refusal", stock() == 1, stock())
        check("only cash on delivery", public("POST", "/orders", {**order_body, "idempotencyKey": str(uuid.uuid4()), "paymentMethod": "CARD"})[0] == 400)
        check("unserved PIN code cannot order", public("POST", "/orders", {**order_body, "idempotencyKey": str(uuid.uuid4()), "customer": {**customer, "pin": "111111"}})[0] == 422)
        check("bad phone number is rejected", public("POST", "/orders", {**order_body, "idempotencyKey": str(uuid.uuid4()), "customer": {**customer, "phone": "12345"}})[0] == 400)

        print("Tracking")
        status, seen = public("POST", "/orders/lookup", {"orderId": oid, "phone": TEST_PHONE})
        check("customer finds the order", status == 200 and seen["id"] == oid, status)
        check("lower-case order ID works", public("POST", "/orders/lookup", {"orderId": oid.lower(), "phone": TEST_PHONE})[0] == 200)
        check("wrong phone number finds nothing", public("POST", "/orders/lookup", {"orderId": oid, "phone": "9000000002"})[0] == 404)

        print("Fulfilment")
        check("cannot skip a step", admin("PATCH", f"/orders/{oid}/status", {"status": "PACKED"})[0] == 409)
        check("accept", admin("PATCH", f"/orders/{oid}/status", {"status": "ACCEPTED"})[0] == 200)
        check("pack", admin("PATCH", f"/orders/{oid}/status", {"status": "PACKED"})[0] == 200)
        check("dispatch needs courier details", admin("PATCH", f"/orders/{oid}/status", {"status": "DISPATCHED"})[0] == 400)
        status, order = admin("PATCH", f"/orders/{oid}/status", {"status": "DISPATCHED", "courier": "Test Courier", "trackingRef": "TC-1"})
        check("dispatch records the courier", status == 200 and order["trackingRef"] == "TC-1", (status, order))
        status, order = admin("PATCH", f"/orders/{oid}/status", {"status": "DELIVERED"})
        check("deliver marks cash collected", status == 200 and order["paymentStatus"] == "PAID", (status, order))
        check("delivered order cannot be cancelled", admin("PATCH", f"/orders/{oid}/status", {"status": "CANCELLED"})[0] == 409)
        seen = public("POST", "/orders/lookup", {"orderId": oid, "phone": TEST_PHONE})[1]
        check("customer sees the timeline", [h.get("status") for h in seen["history"]] == ["PLACED", "ACCEPTED", "PACKED", "DISPATCHED", "DELIVERED"], seen["history"])
        check("customer never sees staff emails", email not in json.dumps(seen))

        print("Refund and replacement")
        check("wrong phone cannot report a problem", public("POST", f"/orders/{oid}/issues", {"phone": "9000000002", "reason": "DAMAGED"})[0] == 404)
        check("change of mind is not a reason", public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "CHANGED_MIND"})[0] == 400)
        status, seen = public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "DAMAGED", "note": "smoke test"})
        check("customer reports a problem", status == 200 and seen["issue"]["status"] == "OPEN", (status, seen))
        check("only one problem per order", public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "EXPIRED"})[0] == 409)
        status, order = admin("PATCH", f"/orders/{oid}/issue", {"decision": "REFUND", "note": "Refunded", "refundRef": "R-1"})
        check("admin resolves it", status == 200 and order["issue"]["status"] == "RESOLVED" and order["issue"]["resolvedBy"] == email, (status, order))
        check("cannot resolve twice", admin("PATCH", f"/orders/{oid}/issue", {"decision": "REJECTED"})[0] == 409)
        seen = public("POST", "/orders/lookup", {"orderId": oid, "phone": TEST_PHONE})[1]
        check("customer sees the outcome", seen["issue"]["decision"] == "REFUND" and "resolvedBy" not in seen["issue"], seen["issue"])

        print("Cancellation")
        key3 = str(uuid.uuid4())
        created["keys"].append(key3)
        status, second = public("POST", "/orders", {**order_body, "idempotencyKey": key3, "items": [{"productId": pid, "qty": 1}]})
        check("last unit can be ordered", status == 201, (status, second))
        created["orders"].append(second["id"])
        check("shop shows it sold out", next(p["stock"] for p in public("GET", "/products")[1]["items"] if p["id"] == pid) == 0)
        status, cancelled = admin("PATCH", f"/orders/{second['id']}/status", {"status": "CANCELLED", "note": "smoke test"})
        check("admin cancels the order", status == 200 and cancelled["status"] == "CANCELLED" and cancelled["paymentStatus"] == "VOID", (status, cancelled))
        check("stock is put back", stock() == 1, stock())

        print("Admin housekeeping")
        status, hidden = admin("PUT", f"/products/{pid}", {**details, "stock": 7, "active": False})
        check("admin edits and hides a product", status == 200 and hidden["stock"] == 7 and not hidden["active"], (status, hidden))
        check("hidden product leaves the shop", all(p["id"] != pid for p in public("GET", "/products")[1]["items"]))
        check("hidden product cannot be ordered", public("POST", "/orders", {**order_body, "idempotencyKey": str(uuid.uuid4())})[0] == 409)
        status, log = admin("GET", "/audit")
        mine = [e for e in log["items"] if e["actor"] == email]
        # 1 area + 1 product + 4 status steps + 1 resolution + 1 cancellation + 1 product edit
        check("every admin change is in the activity log", len(mine) == 9, len(mine))
        check("log records stock adjustments", any("stock 1 → 7" in e["detail"] for e in mine), [e["detail"] for e in mine])
        check("admin removes the delivery area", admin("DELETE", f"/pins/{TEST_PIN}")[0] == 200)
        check("removed area is no longer served", not public("GET", f"/serviceability/{TEST_PIN}")[1]["serviceable"])
    finally:
        print("Cleaning up test records")
        aws.run("cognito-idp", "admin-delete-user", "--user-pool-id", pool, "--username", email)
        keys = [("PIN", TEST_PIN)] + [("ORDER", o) for o in created["orders"]] + [("IDEMP", k) for k in created["keys"]]
        if created["product"]:
            keys.append(("PRODUCT", created["product"]))
        entries = aws.run("dynamodb", "query", payload={
            "TableName": table, "KeyConditionExpression": "pk = :kind", "FilterExpression": "actor = :actor",
            "ExpressionAttributeValues": {":kind": {"S": "AUDIT"}, ":actor": {"S": email}}, "ProjectionExpression": "sk"})
        keys += [("AUDIT", item["sk"]["S"]) for item in entries["Items"]]
        for pk, sk in keys:
            aws.run("dynamodb", "delete-item", payload={"TableName": table, "Key": {"pk": {"S": pk}, "sk": {"S": sk}}})
        print(f"  removed the temporary admin and {len(keys)} test records")


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--stack", default="GroceryStore")
    parser.add_argument("--profile", help="AWS CLI profile")
    parser.add_argument("--region", help="AWS Region (defaults to the profile's)")
    parser.add_argument("--outputs", metavar="FILE", help="read the stack's outputs from the file written by "
                        "'cdk deploy --outputs-file' instead of asking AWS (read-only checks only)")
    parser.add_argument("--full", action="store_true", help="also place and fulfil test orders (cleans up after itself)")
    args = parser.parse_args()
    if args.outputs and args.full:
        parser.error("--full needs AWS access; use --profile instead of --outputs")

    aws = Aws(args.profile, args.region)
    if args.outputs:
        with open(args.outputs) as f:
            outputs = json.load(f)[args.stack]
    else:
        stack = aws.run("cloudformation", "describe-stacks", "--stack-name", args.stack)["Stacks"][0]
        outputs = {o["OutputKey"]: o["OutputValue"] for o in stack["Outputs"]}
    site = Site(outputs["SiteUrl"])
    print(f"Checking {outputs['SiteUrl']}\n")

    read_only_checks(site, outputs)
    if args.full:
        full_checks(site, aws, outputs)

    print(f"\n{'ALL CHECKS PASSED' if not failures else f'{failures} CHECK(S) FAILED'}")
    sys.exit(1 if failures else 0)


if __name__ == "__main__":
    main()
