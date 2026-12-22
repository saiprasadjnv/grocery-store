#!/usr/bin/env python3
"""End-to-end check of a deployed shop. Needs Python 3.9+ and the AWS CLI; nothing else.

    scripts/smoke_test.py --profile my-profile           read-only checks, safe on a live shop
    scripts/smoke_test.py --profile my-profile --full    also places and fulfils test orders
    scripts/smoke_test.py --outputs infra/outputs.json   read-only checks without calling AWS

--full signs in as a temporary admin and two temporary customers, creates a test product (with
pictures) and delivery area, and walks a guest order and an account order through the whole workflow.
Everything it creates is deleted again at the end, including the temporary sign-ins (which are
created without sending any email). While it runs (about 30 seconds) the test product is visible
in the shop.
"""
import argparse
import base64
import json
import os
import os
import re
import secrets
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import uuid

TEST_PIN = "999999"  # not a real PIN code
TEST_PHONE = "9000000001"
ORDER_ID = re.compile(r"GR-[0-9A-Z]{6,7}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}")
# Two real one-pixel pictures, as the base64 text the upload API takes.
TINY_JPEG = ("/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////"
             "////////////////wgALCAABAAEBAREA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxA=")
TINY_PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg=="
BROWSER_ACCEPT = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"  # what a browser sends for <img>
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


def cognito(region, action, payload):
    """Calls Cognito the way the website does: plain HTTPS, no AWS credentials. Returns (status, body)."""
    request = urllib.request.Request(f"https://cognito-idp.{region}.amazonaws.com/", data=json.dumps(payload).encode(), method="POST")
    request.add_header("Content-Type", "application/x-amz-json-1.1")
    request.add_header("X-Amz-Target", f"AWSCognitoIdentityProviderService.{action}")
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, json.loads(response.read() or b"{}")
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read() or b"{}")


def fetch(url, accept=BROWSER_ACCEPT):
    """Loads an address as a browser would load a picture. Returns (status, bytes, headers)."""
    request = urllib.request.Request(url, headers={"Accept": accept} if accept else {})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.status, response.read(), response.headers
    except urllib.error.HTTPError as e:
        return e.code, e.read(), e.headers


def temporary_sign_in(aws, pool, client, label):
    """Creates a throwaway user without sending any email and signs in. Returns (email, token)."""
    email = f"smoke-test-{label}-{secrets.token_hex(4)}@example.com"
    password = "Aa1" + secrets.token_urlsafe(18)
    aws.run("cognito-idp", "admin-create-user", payload={
        "UserPoolId": pool, "Username": email, "MessageAction": "SUPPRESS",
        "UserAttributes": [{"Name": "email", "Value": email}, {"Name": "email_verified", "Value": "true"}]})
    aws.run("cognito-idp", "admin-set-user-password", payload={"UserPoolId": pool, "Username": email, "Password": password, "Permanent": True})
    auth = aws.run("cognito-idp", "initiate-auth", payload={
        "AuthFlow": "USER_PASSWORD_AUTH", "ClientId": client, "AuthParameters": {"USERNAME": email, "PASSWORD": password}})
    return email, auth["AuthenticationResult"]["IdToken"]


def read_only_checks(site, outputs):
    print("Website")
    status, page, headers = site.call("GET", "/")
    page = page.decode() if isinstance(page, bytes) else ""
    check("home page loads", status == 200 and '<div id="app">' in page, status)
    check("home page is re-checked on every visit", headers.get("Cache-Control") == "no-cache", headers.get("Cache-Control"))
    check("security headers are sent", headers.get("X-Content-Type-Options") == "nosniff" and headers.get("Strict-Transport-Security"))
    policy = headers.get("Content-Security-Policy") or ""
    check("pages may only run the site's own scripts", "script-src 'self';" in policy and "frame-ancestors 'none'" in policy, policy)
    check("shop page does not mention the admin page", "admin" not in page.lower())
    script = re.search(r'/assets/[^"]+\.js', page)
    if check("page references its script", bool(script)):
        status, _, headers = site.call("GET", script.group(0), headers={"Accept-Encoding": "gzip"})
        check("script loads", status == 200 and "javascript" in headers.get("Content-Type", ""), status)
        check("script is compressed", headers.get("Content-Encoding") == "gzip", headers.get("Content-Encoding"))
        check("script may be cached for a year", "immutable" in headers.get("Cache-Control", ""), headers.get("Cache-Control"))
    status, config, _ = site.call("GET", "/config.json")
    check("sign-in settings match the stack", status == 200 and config.get("adminClientId") == outputs["UserPoolClientId"]
          and config.get("customerClientId") == outputs["CustomerUserPoolClientId"], config)
    check("missing file is 404", site.call("GET", "/assets/nope.js")[0] == 404)
    check("unknown page opens the app", site.call("GET", "/some/page")[0] == 200)

    print("Admin page")
    for path in ("/admin", "/admin/"):
        status, admin_page, headers = site.call("GET", path)
        admin_page = admin_page.decode() if isinstance(admin_page, bytes) else ""
        check(f"{path} opens the admin page, not the shop", status == 200 and "Fresh Basket · Admin" in admin_page and "/assets/admin-" in admin_page, status)
    check("admin page asks search engines not to list it", "noindex" in admin_page)
    check("admin page is re-checked on every visit", headers.get("Cache-Control") == "no-cache", headers.get("Cache-Control"))

    print("Sign-in")
    region = config.get("region")
    weak = {"Username": "nobody@example.com", "Password": "abcdefg"}  # refused either way, so no account is created
    status, body = cognito(region, "SignUp", {"ClientId": config.get("customerClientId"), **weak})
    check("customers can create accounts, but not with a weak password", status == 400 and "InvalidPasswordException" in body.get("__type", ""), (status, body))
    status, body = cognito(region, "SignUp", {"ClientId": config.get("adminClientId"), **weak})
    check("nobody can sign themselves up as an admin", status == 400 and "NotAuthorizedException" in body.get("__type", ""), (status, body))

    print("Public API")
    status, body, _ = site.call("GET", "/api/health")
    check("health", status == 200 and body == {"ok": True}, (status, body))
    status, body, headers = site.call("GET", "/api/products")
    products = body.get("items", []) if status == 200 else []
    check("catalog lists products", len(products) > 0, status)
    check("prices are whole paise", all(isinstance(p["price"], int) and p["price"] > 0 for p in products))
    check("hidden products are not listed", all(p["active"] for p in products))
    check("API answers are never cached", headers.get("Cache-Control") == "no-store", headers.get("Cache-Control"))
    picture_base = body.get("pictureBase") if status == 200 else None
    check("the catalog says where pictures are served from", picture_base == outputs["PictureBaseUrl"], picture_base)
    if picture_base:
        check("a picture that doesn't exist is 404", fetch(f"{picture_base}/no-such-picture.jpg")[0] == 404)
        check("the pictures can't be listed", fetch(f"{picture_base}/")[0] in (403, 404))
        for p in products:
            for name in p.get("pictures") or []:
                status, _, headers = fetch(f"{picture_base}/{name}")
                check(f"picture of {p['title']} loads", status == 200 and (headers.get("Content-Type") or "").startswith("image/"), (name, status))
    check("bad PIN code is rejected", site.call("GET", "/api/serviceability/abc")[0] == 400)
    check("unknown address is 404", site.call("GET", "/api/nope")[0] == 404)
    check("wrong method is 405", site.call("DELETE", "/api/products")[0] == 405)
    check("empty cart is rejected", site.call("POST", "/api/checkout/quote", {"pin": "560001", "items": []})[0] == 400)
    check("malformed body is rejected", site.call("POST", "/api/checkout/quote", {"pin": "560001", "items": [{"productId": "x", "qty": "2"}]})[0] == 400)

    check("tracking needs a real order ID", site.call("POST", "/api/orders/lookup", {"orderId": "GR-AAAAAA-BBBB-CCCC"})[0] == 404)
    check("tracking refuses anything that is not an order ID", site.call("POST", "/api/orders/lookup", {"orderId": "PRODUCT"})[0] == 404)

    print("Admin and account APIs are locked")
    check("no token is 401", site.call("GET", "/api/admin/orders")[0] == 401)
    check("made-up token is 401", site.call("GET", "/api/admin/orders", token="not.a.token")[0] == 401)
    check("admin writes need a token", site.call("PUT", f"/api/admin/pins/{TEST_PIN}", {"deliveryFee": 0, "eta": "x"})[0] == 401)
    check("stock changes need a token", site.call("POST", "/api/admin/products/p-milk/stock", {"change": 5})[0] == 401)
    check("picture uploads need a token", site.call("POST", "/api/admin/products/p-milk/pictures", {"data": TINY_JPEG})[0] == 401)
    check("picture changes need a token", site.call("PUT", "/api/admin/products/p-milk/pictures", {"pictures": []})[0] == 401)
    check("my orders needs a sign-in", site.call("GET", "/api/account/orders")[0] == 401)
    check("my orders refuses a made-up token", site.call("GET", "/api/account/orders", token="not.a.token")[0] == 401)


def full_checks(site, aws, outputs):
    pool, client, table = outputs["UserPoolId"], outputs["UserPoolClientId"], outputs["TableName"]
    customer_pool, customer_client = outputs["CustomerUserPoolId"], outputs["CustomerUserPoolClientId"]
    created = {"orders": [], "keys": [], "product": None, "users": [], "pictures": []}
    email = None

    try:
        print("Temporary sign-ins")
        email, token = temporary_sign_in(aws, pool, client, "admin")
        created["users"].append((pool, email))
        shopper_email, shopper_token = temporary_sign_in(aws, customer_pool, customer_client, "shopper")
        created["users"].append((customer_pool, shopper_email))
        other_email, other_token = temporary_sign_in(aws, customer_pool, customer_client, "other")
        created["users"].append((customer_pool, other_email))

        def admin(method, path, body=None):
            status, data, _ = site.call(method, f"/api/admin{path}", body, token=token)
            return status, data

        def public(method, path, body=None):
            status, data, _ = site.call(method, f"/api{path}", body)
            return status, data

        def account(method, path, body=None, who=shopper_token):
            status, data, _ = site.call(method, f"/api/account{path}", body, token=who)
            return status, data

        check("signed-in admin can list orders", admin("GET", "/orders")[0] == 200)
        check("signed-in customer can list their orders", account("GET", "/orders") == (200, {"items": []}))
        check("a customer's sign-in is refused by the admin API", site.call("GET", "/api/admin/orders", token=shopper_token)[0] == 401)
        check("an admin's sign-in is refused by the account API", account("GET", "/orders", who=token)[0] == 401)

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

        def stock():
            return next(p["stock"] for p in admin("GET", "/products")[1]["items"] if p["id"] == pid)

        print("Checkout as a guest")
        cart = [{"productId": pid, "qty": 2}]
        status, quote = public("POST", "/checkout/quote", {"pin": TEST_PIN, "items": cart})
        check("quote adds items and delivery", status == 200 and quote["ok"] and (quote["subtotal"], quote["deliveryFee"], quote["total"]) == (2500, 2500, 5000), quote)
        status, quote = public("POST", "/checkout/quote", {"pin": "111111", "items": cart})
        check("unserved PIN code is not ok", status == 200 and not quote["serviceable"] and not quote["ok"], quote)
        status, quote = public("POST", "/checkout/quote", {"pin": TEST_PIN, "items": [{"productId": pid, "qty": 5}]})
        check("short stock is reported with what is left", status == 200 and not quote["ok"] and quote["problems"][0]["available"] == 3, quote)

        customer = {"name": "Smoke Test", "phone": TEST_PHONE, "address": "1 Test Street, Testville", "pin": TEST_PIN}

        def order_body(**changes):
            key = str(uuid.uuid4())
            created["keys"].append(key)
            return {"idempotencyKey": key, "paymentMethod": "COD", "customer": customer, "items": cart, **changes}

        first = order_body()
        status, order = public("POST", "/orders", first)
        check("guest order is placed without signing in", status == 201 and order["status"] == "PLACED" and order["total"] == 5000 and order["paymentStatus"] == "PENDING", (status, order))
        oid = order["id"]
        created["orders"].append(oid)
        check("order ID is long and random", bool(ORDER_ID.fullmatch(oid)), oid)
        status, again = public("POST", "/orders", first)
        check("same request twice gives the same order", status == 200 and again["id"] == oid, (status, again.get("id")))
        check("stock went down once, not twice", stock() == 1, stock())
        status, refused = public("POST", "/orders", order_body())
        check("cannot order more than is left", status == 409 and refused.get("problems"), (status, refused))
        check("stock unchanged after refusal", stock() == 1, stock())
        check("only cash on delivery for now", public("POST", "/orders", order_body(paymentMethod="ONLINE"))[0] == 400)
        check("unserved PIN code cannot order", public("POST", "/orders", order_body(customer={**customer, "pin": "111111"}))[0] == 422)
        check("bad phone number is rejected", public("POST", "/orders", order_body(customer={**customer, "phone": "12345"}))[0] == 400)

        print("Guest tracking by order ID")
        status, seen = public("POST", "/orders/lookup", {"orderId": oid})
        check("the order ID alone finds the order", status == 200 and seen["id"] == oid and seen["total"] == 5000, status)
        check("personal details are masked", seen["customer"] == {"name": "Smoke", "phone": "••••••" + TEST_PHONE[-4:], "pin": TEST_PIN}, seen["customer"])
        check("the address is never shown", "Test Street" not in json.dumps(seen, ensure_ascii=False))
        check("lower-case order ID works", public("POST", "/orders/lookup", {"orderId": f"  {oid.lower()} "})[0] == 200)
        near_miss = oid[:-1] + ("2" if oid[-1] != "2" else "3")
        check("an ID that is one character off finds nothing", public("POST", "/orders/lookup", {"orderId": near_miss})[0] == 404)
        check("a guest order is not in anyone's account", account("GET", f"/orders/{oid}")[0] == 404)

        print("Fulfilment")
        check("cannot skip a step", admin("PATCH", f"/orders/{oid}/status", {"status": "PACKED"})[0] == 409)
        check("accept", admin("PATCH", f"/orders/{oid}/status", {"status": "ACCEPTED"})[0] == 200)
        check("pack", admin("PATCH", f"/orders/{oid}/status", {"status": "PACKED"})[0] == 200)
        check("dispatch needs courier details", admin("PATCH", f"/orders/{oid}/status", {"status": "DISPATCHED"})[0] == 400)
        status, order = admin("PATCH", f"/orders/{oid}/status", {"status": "DISPATCHED", "courier": "Test Courier", "trackingRef": "TC-1"})
        check("dispatch records the courier and tracking number", status == 200 and order["trackingRef"] == "TC-1", (status, order))
        seen = public("POST", "/orders/lookup", {"orderId": oid})[1]
        check("customer sees the tracking number", (seen.get("courier"), seen.get("trackingRef")) == ("Test Courier", "TC-1"), seen)
        status, order = admin("PATCH", f"/orders/{oid}/status", {"status": "DELIVERED"})
        check("deliver marks cash collected", status == 200 and order["paymentStatus"] == "PAID", (status, order))
        check("delivered order cannot be cancelled", admin("PATCH", f"/orders/{oid}/status", {"status": "CANCELLED"})[0] == 409)
        seen = public("POST", "/orders/lookup", {"orderId": oid})[1]
        check("customer sees the timeline", [h.get("status") for h in seen["history"]] == ["PLACED", "ACCEPTED", "PACKED", "DISPATCHED", "DELIVERED"], seen["history"])
        check("customer never sees staff emails", email not in json.dumps(seen))

        print("Refund and replacement")
        check("a guest needs the order's phone number to report a problem", public("POST", f"/orders/{oid}/issues", {"reason": "DAMAGED"})[0] == 400)
        check("wrong phone cannot report a problem", public("POST", f"/orders/{oid}/issues", {"phone": "9000000002", "reason": "DAMAGED"})[0] == 404)
        check("change of mind is not a reason", public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "CHANGED_MIND"})[0] == 400)
        status, seen = public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "DAMAGED", "note": "smoke test"})
        check("guest reports a problem", status == 200 and seen["issue"]["status"] == "OPEN" and "address" not in seen["customer"], (status, seen))
        check("only one problem per order", public("POST", f"/orders/{oid}/issues", {"phone": TEST_PHONE, "reason": "EXPIRED"})[0] == 409)
        status, order = admin("PATCH", f"/orders/{oid}/issue", {"decision": "REFUND", "note": "Refunded", "refundRef": "R-1"})
        check("admin resolves it", status == 200 and order["issue"]["status"] == "RESOLVED" and order["issue"]["resolvedBy"] == email, (status, order))
        check("cannot resolve twice", admin("PATCH", f"/orders/{oid}/issue", {"decision": "REJECTED"})[0] == 409)
        seen = public("POST", "/orders/lookup", {"orderId": oid})[1]
        check("customer sees the outcome", seen["issue"]["decision"] == "REFUND" and "resolvedBy" not in seen["issue"], seen["issue"])

        print("Inventory")
        status, product = admin("POST", f"/products/{pid}/stock", {"change": 4, "reason": "Delivery received"})
        check("admin adds stock", status == 200 and product["stock"] == 5, (status, product))
        status, product = admin("POST", f"/products/{pid}/stock", {"change": -1, "reason": "Damaged"})
        check("admin takes stock off", status == 200 and product["stock"] == 4, (status, product))
        status, refused = admin("POST", f"/products/{pid}/stock", {"change": -10})
        check("stock cannot go below zero", status == 409 and "Stock is 4 now" in refused.get("message", ""), (status, refused))
        check("a change of zero is rejected", admin("POST", f"/products/{pid}/stock", {"change": 0})[0] == 400)
        check("a fractional change is rejected", admin("POST", f"/products/{pid}/stock", {"change": 1.5})[0] == 400)
        check("unknown product is 404", admin("POST", "/products/p-nope/stock", {"change": 1})[0] == 404)
        check("a customer cannot change stock", site.call("POST", f"/api/admin/products/{pid}/stock", {"change": 100}, token=shopper_token)[0] == 401)
        check("stock is exactly what the admin set", stock() == 4, stock())
        check("the shop shows the new stock", next(p["stock"] for p in public("GET", "/products")[1]["items"] if p["id"] == pid) == 4)

        print("Product pictures")
        # As large as a real photo is once the admin page has shrunk it: the upload and the download
        # both have to cope with that, not just with a one-pixel picture.
        photo_bytes = base64.b64decode(TINY_JPEG) + os.urandom(400_000)
        status, product = admin("POST", f"/products/{pid}/pictures", {"data": base64.b64encode(photo_bytes).decode()})
        check("admin uploads a picture the size of a real photo", status == 201 and len(product.get("pictures") or []) == 1, (status, product))
        photo = product["pictures"][0]
        created["pictures"].append(photo)
        status, product = admin("POST", f"/products/{pid}/pictures", {"data": TINY_PNG})
        check("a second picture goes after the first", status == 201 and product["pictures"][:1] == [photo] and len(product["pictures"]) == 2, (status, product))
        drawing = product["pictures"][1]
        created["pictures"].append(drawing)
        check("the file type comes from the picture itself", photo.endswith(".jpg") and drawing.endswith(".png"), (photo, drawing))
        base = public("GET", "/products")[1]["pictureBase"]
        status, served, headers = fetch(f"{base}/{photo}")
        check("shoppers can load the picture", status == 200 and headers.get("Content-Type") == "image/jpeg", (status, headers.get("Content-Type")))
        check("it is served byte for byte as uploaded", served == photo_bytes, len(served))
        check("it may be cached for a year", "immutable" in (headers.get("Cache-Control") or ""), headers.get("Cache-Control"))
        check("browsers are told not to guess its type", headers.get("X-Content-Type-Options") == "nosniff")
        status, served, headers = fetch(f"{base}/{drawing}", accept=None)
        check("the second picture loads too", status == 200 and headers.get("Content-Type") == "image/png" and served == base64.b64decode(TINY_PNG), (status, headers.get("Content-Type"), len(served)))
        status, product = admin("PUT", f"/products/{pid}/pictures", {"pictures": [drawing, photo]})
        check("admin puts the second picture first", status == 200 and product["pictures"] == [drawing, photo], (status, product))
        in_shop = next(p for p in public("GET", "/products")[1]["items"] if p["id"] == pid)
        check("the shop lists the pictures in the admin's order", in_shop.get("pictures") == [drawing, photo], in_shop.get("pictures"))
        check("the order can only name the product's own pictures", admin("PUT", f"/products/{pid}/pictures", {"pictures": [drawing, "p-milk-other.jpg"]})[0] == 400)
        check("a picture can't be listed twice", admin("PUT", f"/products/{pid}/pictures", {"pictures": [drawing, drawing]})[0] == 400)
        not_a_picture = base64.b64encode(b"<html><script>alert(1)</script></html>").decode()
        status, refusal = admin("POST", f"/products/{pid}/pictures", {"data": not_a_picture})
        check("a file that is not a picture is rejected", status == 400 and "Only JPEG, PNG and WebP" in refusal.get("message", ""), (status, refusal))
        too_big = base64.b64encode(base64.b64decode(TINY_JPEG) + bytes(1_000_000)).decode()
        status, refusal = admin("POST", f"/products/{pid}/pictures", {"data": too_big})
        check("a picture over 1 MB is rejected", status == 400 and "too large" in refusal.get("message", ""), (status, refusal))
        check("a far larger upload is refused unread", admin("POST", f"/products/{pid}/pictures", {"data": too_big * 2})[0] == 413)
        after_refusals = next(p for p in public("GET", "/products")[1]["items"] if p["id"] == pid)
        check("refused uploads add nothing", after_refusals.get("pictures") == [drawing, photo], after_refusals.get("pictures"))
        check("a customer cannot upload pictures", site.call("POST", f"/api/admin/products/{pid}/pictures", {"data": TINY_JPEG}, token=shopper_token)[0] == 401)
        status, product = admin("PUT", f"/products/{pid}/pictures", {"pictures": [drawing]})
        check("admin removes a picture", status == 200 and product["pictures"] == [drawing], (status, product))
        check("a removed picture can no longer be loaded", fetch(f"{base}/{photo}")[0] == 404)
        check("the picture that was kept still loads", fetch(f"{base}/{drawing}")[0] == 200)

        print("Ordering with an account")
        mine = order_body(items=[{"productId": pid, "qty": 4}])
        status, second = account("POST", "/orders", mine)
        check("signed-in customer places an order", status == 201 and second["status"] == "PLACED", (status, second))
        sid = second["id"]
        created["orders"].append(sid)
        check("the answer carries no account details", "accountId" not in second and "accountEmail" not in second, second)
        check("shop shows it sold out", next(p["stock"] for p in public("GET", "/products")[1]["items"] if p["id"] == pid) == 0)
        listed = []
        for _ in range(10):  # the "my orders" index catches up a moment after the order is saved
            listed = account("GET", "/orders")[1]["items"]
            if listed:
                break
            time.sleep(0.5)
        check("it is listed under My orders", [o["id"] for o in listed] == [sid], [o["id"] for o in listed])
        check("My orders has only the customer's own orders, not the guest order", oid not in [o["id"] for o in listed])
        status, full = account("GET", f"/orders/{sid}")
        check("the owner sees the order in full", status == 200 and full["customer"] == customer, (status, full))
        check("another customer cannot open it", account("GET", f"/orders/{sid}", who=other_token)[0] == 404)
        check("another customer's My orders is empty", account("GET", "/orders", who=other_token)[1] == {"items": []})
        check("another customer cannot report a problem with it", account("POST", f"/orders/{sid}/issues", {"reason": "DAMAGED"}, who=other_token)[0] == 404)
        status, tracked = public("POST", "/orders/lookup", {"orderId": sid})
        check("tracking it by order ID still masks the details", status == 200 and "address" not in tracked["customer"] and shopper_email not in json.dumps(tracked), tracked)
        in_admin = next(o for o in admin("GET", "/orders")[1]["items"] if o["id"] == sid)
        check("admin sees which account placed it", in_admin.get("accountEmail") == shopper_email, in_admin.get("accountEmail"))
        guest_in_admin = next(o for o in admin("GET", "/orders")[1]["items"] if o["id"] == oid)
        check("admin sees the first order as a guest order", "accountId" not in guest_in_admin)
        status, reported = account("POST", f"/orders/{sid}/issues", {"reason": "NOT_DELIVERED", "note": "smoke test"})
        check("the owner reports a problem without a phone number", status == 200 and reported["issue"]["status"] == "OPEN", (status, reported))

        print("Cancellation")
        status, cancelled = admin("PATCH", f"/orders/{sid}/status", {"status": "CANCELLED", "note": "smoke test"})
        check("admin cancels the order", status == 200 and cancelled["status"] == "CANCELLED" and cancelled["paymentStatus"] == "VOID", (status, cancelled))
        check("stock is put back", stock() == 4, stock())
        check("the customer sees it cancelled", account("GET", f"/orders/{sid}")[1]["status"] == "CANCELLED")

        print("Admin housekeeping")
        status, hidden = admin("PUT", f"/products/{pid}", {**details, "stock": 7, "active": False})
        check("admin edits and hides a product", status == 200 and hidden["stock"] == 7 and not hidden["active"], (status, hidden))
        check("editing a product keeps its pictures", hidden.get("pictures") == [drawing], hidden.get("pictures"))
        check("hidden product leaves the shop", all(p["id"] != pid for p in public("GET", "/products")[1]["items"]))
        check("hidden product cannot be ordered", public("POST", "/orders", order_body())[0] == 409)
        status, log = admin("GET", "/audit")
        entries = [e for e in log["items"] if e["actor"] == email]
        # 1 area + 1 product + 4 status steps + 1 resolution + 2 stock adjustments + 2 pictures added
        # + 2 picture changes (reorder, remove) + 1 cancellation + 1 product edit
        check("every admin change is in the activity log", len(entries) == 15, len(entries))
        check("log records picture changes", sorted(e["detail"] for e in entries if e["action"] == "PICTURES_CHANGED")
              == ["Smoke test item: 1 picture removed", "Smoke test item: pictures reordered"])
        adjustments = sorted(e["detail"] for e in entries if e["action"] == "STOCK_ADJUSTED")
        check("log records stock adjustments with their reason", adjustments == ["Smoke test item: stock +4 (Delivery received)", "Smoke test item: stock -1 (Damaged)"], adjustments)
        check("log records stock set by editing a product", any("stock 4 → 7" in e["detail"] for e in entries), [e["detail"] for e in entries])
        check("admin removes the delivery area", admin("DELETE", f"/pins/{TEST_PIN}")[0] == 200)
        check("removed area is no longer served", not public("GET", f"/serviceability/{TEST_PIN}")[1]["serviceable"])
    finally:
        print("Cleaning up test records")
        for user_pool, username in created["users"]:
            aws.run("cognito-idp", "admin-delete-user", "--user-pool-id", user_pool, "--username", username)
        for name in created["pictures"]:
            aws.run("s3api", "delete-object", "--bucket", outputs["PictureBucketName"], "--key", f"products/{name}")
        keys = [("PIN", TEST_PIN)] + [("ORDER", o) for o in created["orders"]] + [("IDEMP", k) for k in created["keys"]]
        if created["product"]:
            keys.append(("PRODUCT", created["product"]))
        if email:
            entries = aws.run("dynamodb", "query", payload={
                "TableName": table, "KeyConditionExpression": "pk = :kind", "FilterExpression": "actor = :actor",
                "ExpressionAttributeValues": {":kind": {"S": "AUDIT"}, ":actor": {"S": email}}, "ProjectionExpression": "sk"})
            keys += [("AUDIT", item["sk"]["S"]) for item in entries["Items"]]
        for pk, sk in keys:
            aws.run("dynamodb", "delete-item", payload={"TableName": table, "Key": {"pk": {"S": pk}, "sk": {"S": sk}}})
        print(f"  removed {len(created['users'])} temporary sign-ins, {len(created['pictures'])} test pictures and {len(keys)} test records")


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
