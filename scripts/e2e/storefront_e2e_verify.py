#!/usr/bin/env python3
"""
Self-contained Exhaustive + Adversarial Storefront E2E verification suite for Rafaga Backend.

Designed to run both:
  - In GitHub Actions CI on every Pull Request to `main` (auto-seeds an isolated tenant
    against a fresh test DB + Redis + Keycloak stack), and
  - Locally against a running backend (`BACKEND_URL=http://127.0.0.1:3117`).

Covers ALL 17 /api/storefront/* endpoints across happy paths (200), validation/auth/not-found
paths (400 / 401 / 403 / 404 / 409), and adversarial/fuzzing inputs.
ANY HTTP 500 response is treated as a hard failure.
"""

from __future__ import annotations

import http.cookiejar
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

BACKEND_URL = os.environ.get("BACKEND_URL", "http://127.0.0.1:3117").rstrip("/")
TENANT_HOST = os.environ.get("E2E_TENANT_HOST", "e2e-store.rafaga.local")
PLATFORM_ADMIN_USER = os.environ.get("PLATFORM_ADMIN_USER", "platform-admin")
PLATFORM_ADMIN_PASS = os.environ.get("PLATFORM_ADMIN_PASS", "rafaga_dev_password")
STORE_MANAGER_USER = os.environ.get("E2E_MANAGER_USER", "e2e-store-admin")
STORE_MANAGER_PASS = os.environ.get("E2E_MANAGER_PASS", "E2eStore2026!")

FAILURES: list[str] = []
SERVER_500S: list[str] = []
TOTAL_CHECKS = 0


def make_opener():
    cj = http.cookiejar.CookieJar()
    return urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj)), cj


def http_req(
    opener,
    method: str,
    path: str,
    body: dict | str | None = None,
    token: str | None = None,
    host: str | None = None,
    cookie_jar: dict[str, str] | None = None,
) -> tuple[int, dict[str, str], bytes]:
    url = path if path.startswith("http") else f"{BACKEND_URL}{path}"
    if isinstance(body, str):
        data = body.encode("utf-8")
    elif body is not None:
        data = json.dumps(body).encode("utf-8")
    else:
        data = None
    headers = {"Accept": "application/json"}
    if data is not None:
        headers["Content-Type"] = "application/json"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if host:
        headers["Host"] = host
    if cookie_jar:
        headers["Cookie"] = "; ".join(f"{k}={v}" for k, v in cookie_jar.items())
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with opener.open(req, timeout=20) as resp:
            if cookie_jar is not None:
                for sc in resp.headers.get_all("Set-Cookie") or []:
                    pair = sc.split(";", 1)[0]
                    if "=" in pair:
                        k, v = pair.split("=", 1)
                        cookie_jar[k.strip()] = v.strip()
            return resp.status, dict(resp.headers.items()), resp.read()
    except urllib.error.HTTPError as err:
        if cookie_jar is not None:
            for sc in err.headers.get_all("Set-Cookie") or []:
                pair = sc.split(";", 1)[0]
                if "=" in pair:
                    k, v = pair.split("=", 1)
                    cookie_jar[k.strip()] = v.strip()
        return err.code, dict(err.headers.items()), err.read()


def snippet(raw: bytes) -> str:
    return raw.decode("utf-8", errors="ignore")[:200].replace("\n", " ")


def expect_json(opener, method: str, path: str, **kwargs):
    st, _, raw = http_req(opener, method, path, **kwargs)
    if st not in (200, 201):
        raise RuntimeError(f"Setup failed: {method} {path} -> {st}: {snippet(raw)}")
    return json.loads(raw) if raw else {}


def check(name: str, condition: bool, detail: str = "", status: int | None = None) -> None:
    global TOTAL_CHECKS
    TOTAL_CHECKS += 1
    if status is not None and status >= 500:
        msg = f"[500 BUG] {name}: status={status} {detail}"
        SERVER_500S.append(msg)
        FAILURES.append(msg)
        print(f"  [500!] {msg}")
        return
    if condition:
        print(f"  [PASS] {name}")
    else:
        msg = f"{name}: {detail}" if detail else name
        FAILURES.append(msg)
        print(f"  [FAIL] {msg}")


def seed_e2e_tenant(admin_opener) -> dict:
    """Provision an isolated tenant, categories, active products, price tiers, variants, and stock."""
    print(f"[setup] Seeding isolated E2E tenant '{TENANT_HOST}' against {BACKEND_URL}...")

    login_data = expect_json(
        admin_opener,
        "POST",
        "/api/public/auth/login",
        body={"username": PLATFORM_ADMIN_USER, "password": PLATFORM_ADMIN_PASS},
    )
    super_token = login_data["accessToken"]

    plans = expect_json(admin_opener, "GET", "/api/admin/plans", token=super_token)
    if not plans:
        raise RuntimeError("No subscription plans found")
    plan_id = next((p["id"] for p in plans if "enterprise" in (p.get("code") or "").lower()), plans[0]["id"])

    tenants_page = expect_json(admin_opener, "GET", "/api/admin/tenants?size=100", token=super_token)
    existing = next(
        (t for t in tenants_page.get("content", []) if TENANT_HOST in (t.get("domains") or [])),
        None,
    )
    if existing:
        tenant_id = existing["id"]
    else:
        created = expect_json(
            admin_opener,
            "POST",
            "/api/admin/tenants",
            token=super_token,
            body={
                "name": "E2E Store",
                "domains": [TENANT_HOST],
                "deploymentMode": "SHARED_DB",
                "planId": plan_id,
            },
        )
        tenant_id = created["id"]

    # Ensure initial domain is ACTIVE (POST /api/admin/tenants starts domains in REQUESTED for Cloudflare onboarding)
    domain_info = expect_json(
        admin_opener, "GET", f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}", token=super_token
    )
    if domain_info.get("status") != "ACTIVE":
        expect_json(
            admin_opener,
            "PUT",
            f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/configuration",
            token=super_token,
            body={"frontendOrigin": "https://e2e-storefront.rafaga.local"},
        )
        transitions = {
            "REQUESTED": ["OWNERSHIP_PENDING", "CERTIFICATE_PENDING", "TARGET_PENDING"],
            "OWNERSHIP_PENDING": ["CERTIFICATE_PENDING", "TARGET_PENDING"],
            "CERTIFICATE_PENDING": ["TARGET_PENDING"],
            "TARGET_PENDING": [],
        }.get(domain_info.get("status"), [])
        for next_status in transitions:
            expect_json(
                admin_opener,
                "POST",
                f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/transition",
                token=super_token,
                body={"targetStatus": next_status},
            )
        expect_json(
            admin_opener,
            "POST",
            f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/activate",
            token=super_token,
        )

    st, _, raw = http_req(
        admin_opener,
        "POST",
        f"/api/admin/tenants/{tenant_id}/users",
        token=super_token,
        body={
            "username": STORE_MANAGER_USER,
            "firstName": "E2E",
            "lastName": "Manager",
            "email": "e2e-manager@rafaga.local",
            "password": STORE_MANAGER_PASS,
            "role": "STORE_MANAGER",
        },
    )
    if st not in (200, 201, 409):
        raise RuntimeError(f"Failed creating store manager: {st} {snippet(raw)}")

    mgr_token = expect_json(
        admin_opener,
        "POST",
        "/api/public/auth/login",
        host=TENANT_HOST,
        body={"username": STORE_MANAGER_USER, "password": STORE_MANAGER_PASS},
    )["accessToken"]

    expect_json(
        admin_opener,
        "PUT",
        "/api/tenant/settings",
        token=mgr_token,
        host=TENANT_HOST,
        body={
            "displayName": "E2E Store",
            "currency": "COP",
            "timezone": "America/Bogota",
            "contactEmail": "e2e@rafaga.local",
            "contactPhone": "@e2e_store",
            "whatsappNumber": "@e2e_store",
            "address": "Calle 82 #12-40, Bogota",
            "primaryColor": "#141210",
            "accentColor": "#6b1d2b",
            "instagramUrl": "https://instagram.com/e2e_store",
            "facebookUrl": "https://facebook.com/e2e_store",
            "tiktokUrl": "https://tiktok.com/@e2e_store",
        },
    )

    # Categories
    cat_tree = expect_json(admin_opener, "GET", "/api/categories", token=mgr_token, host=TENANT_HOST)
    cat_map = {c["slug"]: c["id"] for c in cat_tree}
    for slug, name, order in [("sastreria", "Sastreria", 1), ("pantalones", "Pantalones", 2)]:
        if slug not in cat_map:
            created_cat = expect_json(
                admin_opener,
                "POST",
                "/api/categories",
                token=mgr_token,
                host=TENANT_HOST,
                body={"name": name, "slug": slug, "parentId": None, "displayOrder": order},
            )
            cat_map[slug] = created_cat["id"]

    # Products (including priceTiers, compareAtPrice, featured, slug, variant attributes, stock)
    existing_products = expect_json(
        admin_opener, "GET", "/api/products?size=100", token=mgr_token, host=TENANT_HOST
    ).get("content", [])
    by_sku = {p["sku"]: p for p in existing_products}

    specs = [
        {
            "sku": "E2E-BLZ-001",
            "name": "Blazer Sastre Lino Marfil",
            "slug": "blazer-sastre-lino-marfil",
            "description": "Blazer estructurado para E2E.",
            "basePrice": 289000,
            "compareAtPrice": 349000,
            "featured": True,
            "featuredOrder": 1,
            "categoryId": cat_map["sastreria"],
            "priceTiers": [
                {"tierCode": "WHOLESALE_6", "label": "Mayorista 6+", "minQuantity": 6, "discountPercent": 25},
                {"tierCode": "WHOLESALE_12", "label": "Mayorista 12+", "minQuantity": 12, "discountPercent": 30},
            ],
            "variants": [
                ("E2E-BLZ-001-XS", "Talla XS", {"talla": "XS", "color": "Marfil"}),
                ("E2E-BLZ-001-S", "Talla S", {"talla": "S", "color": "Marfil"}),
                ("E2E-BLZ-001-M", "Talla M", {"talla": "M", "color": "Marfil"}),
            ],
        },
        {
            "sku": "E2E-PNT-002",
            "name": "Pantalon Pinzas Obsidiana",
            "slug": "pantalon-pinzas-obsidiana",
            "description": "Pantalon wide-leg para E2E.",
            "basePrice": 198000,
            "compareAtPrice": None,
            "featured": True,
            "featuredOrder": 2,
            "categoryId": cat_map["pantalones"],
            "priceTiers": [
                {"tierCode": "WHOLESALE_6", "label": "Mayorista 6+", "minQuantity": 6, "discountPercent": 25},
            ],
            "variants": [
                ("E2E-PNT-002-6", "Talla 6", {"talla": "6", "color": "Negro"}),
                ("E2E-PNT-002-8", "Talla 8", {"talla": "8", "color": "Negro"}),
            ],
        },
    ]

    seeded_products = []
    for spec in specs:
        if spec["sku"] in by_sku:
            product = by_sku[spec["sku"]]
        else:
            product = expect_json(
                admin_opener,
                "POST",
                "/api/products",
                token=mgr_token,
                host=TENANT_HOST,
                body={
                    "sku": spec["sku"],
                    "name": spec["name"],
                    "slug": spec["slug"],
                    "description": spec["description"],
                    "basePrice": spec["basePrice"],
                    "compareAtPrice": spec["compareAtPrice"],
                    "featured": spec["featured"],
                    "featuredOrder": spec["featuredOrder"],
                    "categoryIds": [spec["categoryId"]],
                    "priceTiers": spec["priceTiers"],
                    "variants": [
                        {"sku": v_sku, "name": v_name, "attributes": v_attrs, "priceAdjustment": 0}
                        for v_sku, v_name, v_attrs in spec["variants"]
                    ],
                },
            )

        pid = product["id"]
        # Activate and regression-test PUT with matching priceTiers (must NOT 409!)
        product = expect_json(
            admin_opener,
            "PUT",
            f"/api/products/{pid}",
            token=mgr_token,
            host=TENANT_HOST,
            body={
                "name": spec["name"],
                "slug": spec["slug"],
                "description": spec["description"],
                "basePrice": spec["basePrice"],
                "compareAtPrice": spec["compareAtPrice"],
                "status": "ACTIVE",
                "featured": spec["featured"],
                "featuredOrder": spec["featuredOrder"],
                "categoryIds": [spec["categoryId"]],
                "priceTiers": spec["priceTiers"],
            },
        )
        # Ensure stock on every variant
        for v in product.get("variants", []):
            st_stock, _, raw_stock = http_req(
                admin_opener,
                "GET",
                f"/api/stock/{pid}?variantId={urllib.parse.quote(v['id'])}",
                token=mgr_token,
                host=TENANT_HOST,
            )
            qty = json.loads(raw_stock).get("availableQuantity", 0) if st_stock == 200 else 0
            if qty < 10:
                expect_json(
                    admin_opener,
                    "POST",
                    f"/api/stock/{pid}/adjust",
                    token=mgr_token,
                    host=TENANT_HOST,
                    body={"variantId": v["id"], "delta": 20, "notes": "E2E seed stock"},
                )
        seeded_products.append(product)

    print(f"[setup] Ready: tenant={tenant_id}, products={len(seeded_products)}\n")
    return {"products": seeded_products}


def main() -> int:
    admin_opener, _ = make_opener()
    seeded = seed_e2e_tenant(admin_opener)
    products = seeded["products"]
    blazer = products[0]
    pid = blazer["id"]
    slug = blazer["slug"]
    variant = blazer["variants"][0]

    opener, _ = make_opener()

    # 1. Settings, Branding, Categories (#1 - #4)
    print("1) Settings, Branding & Categories")
    st, _, raw = http_req(opener, "GET", "/api/storefront/settings", host=TENANT_HOST)
    settings = json.loads(raw) if st == 200 else {}
    check("GET /api/storefront/settings -> 200", st == 200 and settings.get("whatsappNumber") == "@e2e_store", f"got {st}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/branding", host=TENANT_HOST)
    check("GET /api/storefront/branding -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/categories", host=TENANT_HOST)
    cats = json.loads(raw) if st == 200 else []
    check("GET /api/storefront/categories -> 200 (>=2)", st == 200 and len(cats) >= 2, f"got {st}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/categories/sastreria", host=TENANT_HOST)
    check("GET /api/storefront/categories/sastreria -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/categories/no-existe-slug", host=TENANT_HOST)
    check("GET /api/storefront/categories/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/categories/'%20OR%201=1--", host=TENANT_HOST)
    check("GET /api/storefront/categories/SQLi -> 400/404", st in (400, 404), f"got {st} {snippet(raw)}", status=st)

    # 2. Products List, Filters & Adversarial Fuzzing (#5)
    print("\n2) Products List, Filters & Adversarial Fuzzing")
    filter_cases = [
        ("All active products", "/api/storefront/products?page=0&size=20", 2),
        ("Category sastreria", "/api/storefront/products?categorySlug=sastreria&page=0&size=20", 1),
        ("Unknown categorySlug -> empty 200", "/api/storefront/products?categorySlug=no-existe&page=0&size=20", 0),
        ("Single size S", "/api/storefront/products?attributeKey=talla&attributeValue=S&page=0&size=20", 1),
        ("Multi size XS,6", "/api/storefront/products?attributeKey=talla&attributeValue=XS,6&page=0&size=20", 2),
        ("Category + Multi size + Price sort", "/api/storefront/products?categorySlug=sastreria&attributeKey=talla&attributeValue=S,M&sort=basePrice%2Casc&page=0&size=20", 1),
        ("Sort name asc", "/api/storefront/products?sort=name%2Casc&page=0&size=20", 2),
        ("Sort basePrice desc", "/api/storefront/products?sort=basePrice%2Cdesc&page=0&size=20", 2),
        ("On sale only", "/api/storefront/products?onSale=true&page=0&size=20", 1),
        ("Search q=blazer", "/api/storefront/products?q=blazer&page=0&size=20", 1),
        ("Price range 150k..250k", "/api/storefront/products?minPrice=150000&maxPrice=250000&page=0&size=20", 1),
    ]
    for label, path, exp_min in filter_cases:
        st, _, raw = http_req(opener, "GET", path, host=TENANT_HOST)
        if st == 200:
            cnt = json.loads(raw).get("totalElements", 0)
            check(f"{label} -> 200 ({cnt})", cnt >= exp_min, f"got {cnt}", status=st)
        else:
            check(f"{label} -> 200", False, f"got {st} {snippet(raw)}", status=st)

    adversarial_queries = [
        ("Invalid sort field -> 400 (NEVER 500)", "/api/storefront/products?sort=campoInventado,asc", (400,)),
        ("SQLi in sort -> 400 (NEVER 500)", "/api/storefront/products?sort=basePrice;DROP%20TABLE%20products,asc", (400,)),
        ("Non-numeric minPrice=abc -> 400", "/api/storefront/products?minPrice=abc", (400,)),
        ("Negative minPrice=-500 -> 200/400", "/api/storefront/products?minPrice=-500", (200, 400)),
        ("Inverted price range min>max -> 200/400", "/api/storefront/products?minPrice=999999&maxPrice=100", (200, 400)),
        ("Negative page=-1 -> 200/400", "/api/storefront/products?page=-1&size=20", (200, 400)),
        ("Zero size=0 -> 200/400", "/api/storefront/products?page=0&size=0", (200, 400)),
        ("Huge size=50000 -> 200/400", "/api/storefront/products?page=0&size=50000", (200, 400)),
        ("SQLi in q -> 200/400", "/api/storefront/products?q=';%20DROP%20TABLE%20products;--", (200, 400)),
        ("XSS in q -> 200/400", "/api/storefront/products?q=%3Cscript%3Ealert(1)%3C/script%3E", (200, 400)),
        ("Empty commas attributeValue=,,, -> 200/400", "/api/storefront/products?attributeKey=talla&attributeValue=,,,", (200, 400)),
        ("attributeKey without attributeValue -> 200/400", "/api/storefront/products?attributeKey=talla", (200, 400)),
        ("Invalid categoryId UUID -> 400", "/api/storefront/products?categoryId=not-a-uuid", (400,)),
        ("Invalid onSale=maybe -> 400", "/api/storefront/products?onSale=maybe", (400,)),
    ]
    for label, path, allowed in adversarial_queries:
        st, _, raw = http_req(opener, "GET", path, host=TENANT_HOST)
        check(label, st in allowed, f"got {st} {snippet(raw)}", status=st)

    # 3. Featured Products (#6)
    print("\n3) Featured Products")
    for label, path, allowed in [
        ("Featured limit=3 -> 200", "/api/storefront/products/featured?limit=3", (200,)),
        ("Featured limit=0 -> 200/400", "/api/storefront/products/featured?limit=0", (200, 400)),
        ("Featured limit=-5 -> 200/400", "/api/storefront/products/featured?limit=-5", (200, 400)),
        ("Featured limit=9999 -> 200/400", "/api/storefront/products/featured?limit=9999", (200, 400)),
        ("Featured limit=abc -> 400", "/api/storefront/products/featured?limit=abc", (400,)),
    ]:
        st, _, raw = http_req(opener, "GET", path, host=TENANT_HOST)
        check(label, st in allowed, f"got {st} {snippet(raw)}", status=st)

    # 4. Product by ID, Slug, Images, Availability (#7 - #10)
    print("\n4) Product Detail, Slug, Images & Availability")
    for label, path, allowed in [
        ("GET /products/{id} -> 200", f"/api/storefront/products/{pid}", (200,)),
        ("GET /products/{missing-uuid} -> 404", "/api/storefront/products/00000000-0000-0000-0000-000000000000", (404,)),
        ("GET /products/not-a-uuid -> 400", "/api/storefront/products/not-a-uuid", (400,)),
        ("GET /products/slug/{slug} -> 200", f"/api/storefront/products/slug/{slug}", (200,)),
        ("GET /products/slug/{missing} -> 404", "/api/storefront/products/slug/slug-inexistente-999", (404,)),
        ("GET /products/{id}/images -> 200", f"/api/storefront/products/{pid}/images", (200,)),
        ("GET /products/not-a-uuid/images -> 400", "/api/storefront/products/not-a-uuid/images", (400,)),
        ("GET /products/{id}/availability -> 200", f"/api/storefront/products/{pid}/availability", (200,)),
        ("GET /products/{missing}/availability -> 200/404", "/api/storefront/products/00000000-0000-0000-0000-000000000000/availability", (200, 404)),
        ("GET /products/not-a-uuid/availability -> 400", "/api/storefront/products/not-a-uuid/availability", (400,)),
    ]:
        st, _, raw = http_req(opener, "GET", path, host=TENANT_HOST)
        check(label, st in allowed, f"got {st} {snippet(raw)}", status=st)

    # 5. Guest Cart, Validation/Abuse, DELETE, Checkout & Receipt (#11 - #15)
    print("\n5) Guest Cart, Validation Errors, DELETE, Checkout & Receipt")
    cart_opener, _ = make_opener()
    guest_cookies: dict[str, str] = {}
    st, _, raw = http_req(cart_opener, "GET", "/api/storefront/carts/current", host=TENANT_HOST, cookie_jar=guest_cookies)
    check("GET /api/storefront/carts/current -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req(cart_opener, "POST", "/api/storefront/carts/current/checkout", host=TENANT_HOST, body={"fullName": "Empty"}, cookie_jar=guest_cookies)
    check("POST checkout EMPTY cart -> 400/409", st in (400, 409), f"got {st} {snippet(raw)}", status=st)

    for label, payload, allowed in [
        ("PUT item invalid JSON -> 400", "{broken json", (400,)),
        ("PUT item empty {} -> 400", {}, (400,)),
        ("PUT item quantity=0 -> 400", {"productId": pid, "variantId": variant["id"], "quantity": 0}, (400,)),
        ("PUT item quantity=-3 -> 400", {"productId": pid, "variantId": variant["id"], "quantity": -3}, (400,)),
        ("PUT item quantity=999999 -> 400/409", {"productId": pid, "variantId": variant["id"], "quantity": 999999}, (400, 409)),
        ("PUT item malformed productId -> 400", {"productId": "not-a-uuid", "variantId": variant["id"], "quantity": 1}, (400,)),
        ("PUT item missing productId -> 400/404", {"productId": "00000000-0000-0000-0000-000000000000", "variantId": None, "quantity": 1}, (400, 404)),
        ("PUT item missing variantId -> 400/404", {"productId": pid, "variantId": "00000000-0000-0000-0000-000000000000", "quantity": 1}, (400, 404)),
    ]:
        st, _, raw = http_req(cart_opener, "PUT", "/api/storefront/carts/current/items", host=TENANT_HOST, body=payload, cookie_jar=guest_cookies)
        check(label, st in allowed, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(cart_opener, "DELETE", "/api/storefront/carts/current/items/not-a-uuid", host=TENANT_HOST, cookie_jar=guest_cookies)
    check("DELETE item malformed UUID -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(cart_opener, "DELETE", "/api/storefront/carts/current/items/00000000-0000-0000-0000-000000000000", host=TENANT_HOST, cookie_jar=guest_cookies)
    check("DELETE item non-existent UUID -> 200/404", st in (200, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        cart_opener, "PUT", "/api/storefront/carts/current/items",
        host=TENANT_HOST,
        body={"productId": pid, "variantId": variant["id"], "quantity": 1},
        cookie_jar=guest_cookies,
    )
    cart = json.loads(raw) if st == 200 else {}
    item_id = cart.get("items", [{}])[0].get("id") if cart.get("items") else None
    check("PUT valid cart item -> 200", st == 200 and bool(item_id), f"got {st}", status=st)

    if item_id:
        st, _, raw = http_req(cart_opener, "DELETE", f"/api/storefront/carts/current/items/{item_id}", host=TENANT_HOST, cookie_jar=guest_cookies)
        after_del = json.loads(raw) if st == 200 else {}
        check("DELETE valid cart item -> 200 & empty", st == 200 and len(after_del.get("items", [])) == 0, f"got {st}", status=st)

    st, _, raw = http_req(
        cart_opener, "PUT", "/api/storefront/carts/current/items",
        host=TENANT_HOST,
        body={"productId": pid, "variantId": variant["id"], "quantity": 2},
        cookie_jar=guest_cookies,
    )
    check("Re-add valid item (qty 2) -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req(cart_opener, "POST", "/api/storefront/carts/current/checkout", host=TENANT_HOST, body={"fullName": "Ana", "email": "not-an-email"}, cookie_jar=guest_cookies)
    check("POST checkout invalid email -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(cart_opener, "POST", "/api/storefront/carts/current/checkout", host=TENANT_HOST, body={"fullName": "A" * 500}, cookie_jar=guest_cookies)
    check("POST checkout 500-char fullName -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        cart_opener, "POST", "/api/storefront/carts/current/checkout",
        host=TENANT_HOST,
        body={"fullName": "CI E2E Buyer", "phone": "3001112222", "email": "buyer@rafaga.local"},
        cookie_jar=guest_cookies,
    )
    checked = json.loads(raw) if st == 200 else {}
    token = checked.get("orderPublicToken")
    check("POST valid checkout -> 200 & orderPublicToken", st == 200 and bool(token), f"got {st} {snippet(raw)}", status=st)

    if token:
        st, _, raw = http_req(opener, "GET", f"/api/storefront/orders/{token}", host=TENANT_HOST)
        check("GET /api/storefront/orders/{token} -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req(opener, "GET", "/api/storefront/orders/invalid-token-999", host=TENANT_HOST)
    check("GET /api/storefront/orders/{invalid} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    # 6. Customer Authenticated Endpoints (#16, #17)
    print("\n6) Customer Storefront Endpoints (unauthenticated -> 401/403)")
    st, _, raw = http_req(opener, "GET", "/api/storefront/customer/carts/current", host=TENANT_HOST)
    check("GET /api/storefront/customer/carts/current (no JWT) -> 401/403", st in (401, 403), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(opener, "POST", "/api/storefront/customer/validate", host=TENANT_HOST, body={})
    check("POST /api/storefront/customer/validate (no JWT) -> 400/401/403", st in (400, 401, 403), f"got {st} {snippet(raw)}", status=st)

    print("\n" + "=" * 68)
    print(f"Total storefront E2E checks executed: {TOTAL_CHECKS}")
    if SERVER_500S:
        print(f"CRITICAL — {len(SERVER_500S)} HTTP 500 BUG(S) FOUND:")
        for s in SERVER_500S:
            print(f"  - {s}")
    if FAILURES:
        print(f"STOREFRONT E2E FAILED ({len(FAILURES)} failures):")
        for f in FAILURES:
            print(f"  - {f}")
        return 1
    print("ALL STOREFRONT E2E CHECKS PASSED (0 failures, 0 HTTP 500s)!")
    return 0


if __name__ == "__main__":
    sys.exit(main())
