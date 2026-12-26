#!/usr/bin/env python3
"""
Comprehensive Platform, Admin & Tenant Backoffice E2E + Adversarial Verification Suite.

Covers EVERY non-storefront controller in Rafaga Backend (25 controllers, 100+ endpoints):
  1. Auth (/api/public/auth/login, refresh, logout, forgot-password, reset-password)
  2. Platform Admin (/api/admin/health, operations/overview, tenants/{id}/operations,
     cache/invalidate, plans, store-managers, super-admins)
  3. Tenants, Features, Limits, Domains, Deployment Targets, Target Transitions,
     and Internal Tenant Directory
  4. Tenant Users & Self Profile (/api/admin/tenants/{id}/users, /api/users/me)
  5. Tenant Settings & Capabilities (/api/tenant/settings, /api/tenant/capabilities)
  6. Catalog Admin (/api/categories CRUD, /api/products CRUD + featured + variants CRUD)
  7. Inventory / Stock (/api/stock summary, get, adjust, thresholds, movements)
  8. Customers (/api/customers CRUD)
  9. Authenticated Carts & Orders (/api/carts, /api/orders CRUD + status + report)
 10. Media, Quotas & R2 CORS (/api/media, /api/admin/media/*, media-quota, r2-cors)
 11. Billing Admin, Scheduler & Webhooks (/api/admin/billing/*, /api/internal/billing/scheduler/run,
     /api/public/webhooks/billing/{provider})

Validates happy paths, RBAC (401/403), validation (400), not-found (404), and adversarial inputs.
ANY HTTP 500 response is treated as a hard bug!
"""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
import uuid

BACKEND_URL = os.environ.get("BACKEND_URL", "http://127.0.0.1:3117").rstrip("/")
PLATFORM_ADMIN_USER = os.environ.get("PLATFORM_ADMIN_USER", "platform-admin")
PLATFORM_ADMIN_PASS = os.environ.get("PLATFORM_ADMIN_PASS", "rafaga_dev_password")
TENANT_HOST = os.environ.get("E2E_ADMIN_TENANT_HOST", "e2e-admin.rafaga.local")
MANAGER_USER = os.environ.get("E2E_ADMIN_MANAGER_USER", "e2e-backoffice-mgr")
MANAGER_PASS = os.environ.get("E2E_ADMIN_MANAGER_PASS", "Backoffice2026!")

FAILURES: list[str] = []
SERVER_500S: list[str] = []
TOTAL_CHECKS = 0
MISSING_UUID = "00000000-0000-0000-0000-000000000000"


def http_req(
    method: str,
    path: str,
    body: dict | list | str | None = None,
    token: str | None = None,
    host: str | None = None,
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
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            return resp.status, dict(resp.headers.items()), resp.read()
    except urllib.error.HTTPError as err:
        return err.code, dict(err.headers.items()), err.read()


def snippet(raw: bytes) -> str:
    return raw.decode("utf-8", errors="ignore")[:200].replace("\n", " ")


def parse_json(raw: bytes):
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


def main() -> int:
    print(f"Running EXHAUSTIVE PLATFORM & ADMIN E2E against {BACKEND_URL}\n")

    # =========================================================================
    # 1. Authentication Controller (/api/public/auth/*)
    # =========================================================================
    print("1) Authentication (/api/public/auth/*)")
    st, _, raw = http_req("POST", "/api/public/auth/login", body={"username": "no-user", "password": "wrong"})
    check("POST /auth/login bad credentials -> 401", st == 401, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/public/auth/login", body={})
    check("POST /auth/login empty body -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/public/auth/login", body={"username": PLATFORM_ADMIN_USER, "password": PLATFORM_ADMIN_PASS})
    login_data = parse_json(raw) if st == 200 else {}
    super_token = login_data.get("accessToken")
    refresh_token = login_data.get("refreshToken")
    check("POST /auth/login SUPER_ADMIN -> 200 & tokens", st == 200 and bool(super_token), f"got {st} {snippet(raw)}", status=st)
    if not super_token:
        print("Cannot proceed without SUPER_ADMIN token.")
        return 1

    st, _, raw = http_req("POST", "/api/public/auth/refresh", body={"refreshToken": "invalid-token"})
    check("POST /auth/refresh invalid token -> 400/401", st in (400, 401), f"got {st} {snippet(raw)}", status=st)

    if refresh_token:
        st, _, raw = http_req("POST", "/api/public/auth/refresh", body={"refreshToken": refresh_token})
        refreshed = parse_json(raw) if st == 200 else {}
        check("POST /auth/refresh valid -> 200", st == 200 and bool(refreshed.get("accessToken")), f"got {st} {snippet(raw)}", status=st)
        if refreshed.get("refreshToken"):
            st, _, raw = http_req("POST", "/api/public/auth/logout", body={"refreshToken": refreshed["refreshToken"]})
            check("POST /auth/logout -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/public/auth/forgot-password", body={"email": "nobody@rafaga.local"})
    check("POST /auth/forgot-password -> 200/202/204/400", st in (200, 202, 204, 400), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/public/auth/reset-password", body={"token": "bad", "newPassword": "NewPassword123!"})
    check("POST /auth/reset-password invalid token -> 400/401/404", st in (400, 401, 404), f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 2. Platform System Admin, Plans, Store Managers & Super Admins
    # =========================================================================
    print("\n2) Platform System Admin & Plans")
    st, _, raw = http_req("GET", "/api/admin/health")
    check("GET /api/admin/health unauthenticated -> 401/403", st in (401, 403), f"got {st}", status=st)

    st, _, raw = http_req("GET", "/api/admin/health", token=super_token)
    check("GET /api/admin/health -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/operations/overview", token=super_token)
    check("GET /api/admin/operations/overview -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/admin/cache/invalidate", token=super_token, body={})
    check("POST /api/admin/cache/invalidate -> 200/204/400", st in (200, 204, 400), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/plans", token=super_token)
    plans = parse_json(raw) if st == 200 else []
    check("GET /api/admin/plans -> 200 & non-empty", st == 200 and len(plans) >= 1, f"got {st}", status=st)
    plan_id = next((p["id"] for p in plans if "enterprise" in (p.get("code") or "").lower()), plans[0]["id"])

    st, _, raw = http_req("GET", "/api/admin/store-managers", token=super_token)
    check("GET /api/admin/store-managers -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/admin/super-admins", token=super_token, body={})
    check("POST /api/admin/super-admins empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 3. Tenants, Features, Limits, Domains, Deployment Targets & Directory
    # =========================================================================
    print("\n3) Tenants, Features, Limits, Domains, Targets & Directory")
    st, _, raw = http_req("GET", "/api/admin/tenants?size=100", token=super_token)
    tenants_page = parse_json(raw) if st == 200 else {}
    check("GET /api/admin/tenants -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req("GET", "/api/admin/tenants?sort=badField,asc", token=super_token)
    check("GET /api/admin/tenants invalid sort -> 400 (no 500)", st == 400, f"got {st} {snippet(raw)}", status=st)

    existing_tenant = next(
        (t for t in tenants_page.get("content", []) if TENANT_HOST in (t.get("domains") or [])),
        None,
    )
    if existing_tenant:
        tenant_id = existing_tenant["id"]
    else:
        st, _, raw = http_req(
            "POST",
            "/api/admin/tenants",
            token=super_token,
            body={"name": "E2E Backoffice", "domains": [TENANT_HOST], "deploymentMode": "SHARED_DB", "planId": plan_id},
        )
        check("POST /api/admin/tenants -> 201/200", st in (200, 201), f"got {st} {snippet(raw)}", status=st)
        tenant_id = parse_json(raw).get("id")

    # Ensure initial domain is ACTIVE (POST /api/admin/tenants starts domains in REQUESTED for Cloudflare onboarding)
    st_dom, _, raw_dom = http_req("GET", f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}", token=super_token)
    if st_dom == 200 and parse_json(raw_dom).get("status") != "ACTIVE":
        http_req(
            "PUT",
            f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/configuration",
            token=super_token,
            body={"frontendOrigin": "https://e2e-backoffice-ui.rafaga.local"},
        )
        cur_status = parse_json(raw_dom).get("status")
        for next_status in {
            "REQUESTED": ["OWNERSHIP_PENDING", "CERTIFICATE_PENDING", "TARGET_PENDING"],
            "OWNERSHIP_PENDING": ["CERTIFICATE_PENDING", "TARGET_PENDING"],
            "CERTIFICATE_PENDING": ["TARGET_PENDING"],
            "TARGET_PENDING": [],
        }.get(cur_status, []):
            http_req(
                "POST",
                f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/transition",
                token=super_token,
                body={"targetStatus": next_status},
            )
        http_req("POST", f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}/activate", token=super_token)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}", token=super_token)
    check("GET /api/admin/tenants/{id} -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{MISSING_UUID}", token=super_token)
    check("GET /api/admin/tenants/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        f"/api/admin/tenants/{tenant_id}",
        token=super_token,
        body={"name": "E2E Backoffice", "domains": [TENANT_HOST], "deploymentMode": "SHARED_DB", "planId": plan_id},
    )
    check("PUT /api/admin/tenants/{id} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/deactivate", token=super_token)
    check("POST /api/admin/tenants/{id}/deactivate -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/reactivate", token=super_token)
    check("POST /api/admin/tenants/{id}/reactivate -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/operations", token=super_token)
    check("GET /api/admin/tenants/{id}/operations -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    # Features & Limits
    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/features", token=super_token)
    check("GET /api/admin/tenants/{id}/features -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("PUT", f"/api/admin/tenants/{tenant_id}/features/analytics", token=super_token, body={"enabled": True})
    check("PUT /api/admin/tenants/{id}/features/analytics -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/features/sync", token=super_token)
    check("POST /api/admin/tenants/{id}/features/sync -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/limits", token=super_token)
    check("GET /api/admin/tenants/{id}/limits -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        f"/api/admin/tenants/{tenant_id}/limits",
        token=super_token,
        body={"planId": plan_id, "maxProducts": 500, "maxAssets": 500, "maxStorageBytes": 1073741824, "maxAdminUsers": 10, "maxDomains": 5},
    )
    check("PUT /api/admin/tenants/{id}/limits -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/limits/sync", token=super_token)
    check("POST /api/admin/tenants/{id}/limits/sync -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    # Domains (always exercise sub-action endpoints even if extra domain creation returns 400)
    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/domains", token=super_token)
    check("GET /api/admin/tenants/{id}/domains -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/domains/{TENANT_HOST}", token=super_token)
    check("GET /api/admin/tenants/{id}/domains/{domain} -> 200/404", st in (200, 404), f"got {st} {snippet(raw)}", status=st)

    extra_domain = f"extra-{uuid.uuid4().hex[:6]}.rafaga.local"
    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/domains", token=super_token, body={"domain": extra_domain})
    check("POST /api/admin/tenants/{id}/domains -> 200/201/400", st in (200, 201, 400), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("PUT", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}/configuration", token=super_token, body={})
    check("PUT domain configuration -> 200/400/404", st in (200, 400, 404), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}/suspend", token=super_token)
    check("POST domain suspend -> 200/400/404/409", st in (200, 400, 404, 409), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}/activate", token=super_token)
    check("POST domain activate -> 200/400/404/409", st in (200, 400, 404, 409), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}/retry", token=super_token)
    check("POST domain retry -> 200/400/404/409", st in (200, 400, 404, 409), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}/transition", token=super_token, body={})
    check("POST domain transition -> 200/400/404/409", st in (200, 400, 404, 409), f"got {st} {snippet(raw)}", status=st)
    st, _, raw = http_req("DELETE", f"/api/admin/tenants/{tenant_id}/domains/{extra_domain}", token=super_token)
    check("DELETE domain -> 200/204/400/404/409", st in (200, 204, 400, 404, 409), f"got {st} {snippet(raw)}", status=st)

    # Deployment Targets, Target Transitions & Internal Directory
    st, _, raw = http_req("GET", "/api/admin/deployment-targets", token=super_token)
    check("GET /api/admin/deployment-targets -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/deployment-targets/{MISSING_UUID}", token=super_token)
    check("GET /api/admin/deployment-targets/{missing} -> 400/404", st in (400, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/admin/deployment-targets", token=super_token, body={})
    check("POST /api/admin/deployment-targets empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/deployment-targets/{MISSING_UUID}/verify-health", token=super_token)
    check("POST deployment-targets/{missing}/verify-health -> 400/404", st in (400, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("PUT", f"/api/admin/deployment-targets/{MISSING_UUID}/state", token=super_token, body={})
    check("PUT deployment-targets/{missing}/state -> 400/404", st in (400, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/target-transitions", token=super_token)
    check("GET /api/admin/tenants/{id}/target-transitions -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/target-transitions/prepare", token=super_token, body={})
    check("POST target-transitions/prepare empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    for action in ("validate", "activate", "drain", "rollback"):
        st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/target-transitions/{MISSING_UUID}/{action}", token=super_token)
        check(f"POST target-transitions/{{missing}}/{action} -> 400/404", st in (400, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/internal/tenant-directory")
    check("GET /api/internal/tenant-directory unauth -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 4. Tenant Users Admin & User Self Profile (/api/users/me)
    # =========================================================================
    print("\n4) Tenant Users Admin & Self Profile")
    st, _, raw = http_req(
        "POST",
        f"/api/admin/tenants/{tenant_id}/users",
        token=super_token,
        body={
            "username": MANAGER_USER,
            "firstName": "Backoffice",
            "lastName": "Manager",
            "email": "backoffice@rafaga.local",
            "password": MANAGER_PASS,
            "role": "STORE_MANAGER",
        },
    )
    check("POST /api/admin/tenants/{id}/users -> 200/201/409", st in (200, 201, 409), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/users", token=super_token)
    users_data = parse_json(raw) if st == 200 else []
    users_list = users_data.get("content", users_data) if isinstance(users_data, dict) else users_data
    check("GET /api/admin/tenants/{id}/users -> 200", st == 200 and len(users_list) >= 1, f"got {st}", status=st)

    mgr_user_id = next((u.get("id") for u in users_list if u.get("username") == MANAGER_USER), None)
    if mgr_user_id:
        st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/users/{mgr_user_id}/deactivate", token=super_token)
        check("POST tenant user deactivate -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)
        st, _, raw = http_req("POST", f"/api/admin/tenants/{tenant_id}/users/{mgr_user_id}/activate", token=super_token)
        check("POST tenant user activate -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)
        st, _, raw = http_req(
            "PUT",
            f"/api/admin/tenants/{tenant_id}/users/{mgr_user_id}/password",
            token=super_token,
            body={"newPassword": MANAGER_PASS},
        )
        check("PUT tenant user password -> 200/204/400", st in (200, 204, 400), f"got {st} {snippet(raw)}", status=st)

    # Login as STORE_MANAGER
    st, _, raw = http_req("POST", "/api/public/auth/login", host=TENANT_HOST, body={"username": MANAGER_USER, "password": MANAGER_PASS})
    mgr_token = parse_json(raw).get("accessToken") if st == 200 else None
    check("POST /auth/login STORE_MANAGER -> 200", st == 200 and bool(mgr_token), f"got {st} {snippet(raw)}", status=st)
    if not mgr_token:
        return 1

    # RBAC check: STORE_MANAGER must NOT access SUPER_ADMIN endpoints
    st, _, raw = http_req("GET", "/api/admin/tenants", token=mgr_token, host=TENANT_HOST)
    check("RBAC: STORE_MANAGER GET /api/admin/tenants -> 403", st == 403, f"got {st}", status=st)

    st, _, raw = http_req("GET", "/api/users/me", token=mgr_token, host=TENANT_HOST)
    check("GET /api/users/me -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        "/api/users/me",
        token=mgr_token,
        host=TENANT_HOST,
        body={"firstName": "Backoffice", "lastName": "Updated", "email": "backoffice@rafaga.local"},
    )
    check("PUT /api/users/me -> 200/400", st in (200, 400), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        "/api/users/me/password",
        token=mgr_token,
        host=TENANT_HOST,
        body={"currentPassword": "WrongPassword!", "newPassword": MANAGER_PASS},
    )
    check("PUT /api/users/me/password wrong current -> 400/401", st in (400, 401), f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 5. Tenant Settings & Capabilities
    # =========================================================================
    print("\n5) Tenant Settings & Capabilities")
    st, _, raw = http_req("GET", "/api/tenant/settings", token=mgr_token, host=TENANT_HOST)
    check("GET /api/tenant/settings -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req(
        "PUT",
        "/api/tenant/settings",
        token=mgr_token,
        host=TENANT_HOST,
        body={
            "displayName": "E2E Backoffice Store",
            "currency": "COP",
            "timezone": "America/Bogota",
            "contactEmail": "shop@rafaga.local",
            "whatsappNumber": "@e2e_backoffice",
            "primaryColor": "#141210",
            "accentColor": "#6b1d2b",
            "instagramUrl": "https://instagram.com/e2e",
            "facebookUrl": "https://facebook.com/e2e",
            "tiktokUrl": "https://tiktok.com/@e2e",
        },
    )
    check("PUT /api/tenant/settings valid -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("PUT", "/api/tenant/settings", token=mgr_token, host=TENANT_HOST, body={"instagramUrl": "javascript:alert(1)"})
    check("PUT /api/tenant/settings XSS URL -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/tenant/capabilities", token=mgr_token, host=TENANT_HOST)
    check("GET /api/tenant/capabilities -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 6. Catalog Admin: Categories & Products + Variants + Featured
    # =========================================================================
    print("\n6) Catalog Admin (Categories, Products, Variants, Featured)")
    cat_slug = f"cat-{uuid.uuid4().hex[:6]}"
    st, _, raw = http_req(
        "POST",
        "/api/categories",
        token=mgr_token,
        host=TENANT_HOST,
        body={"name": "E2E Cat", "slug": cat_slug, "parentId": None, "displayOrder": 1},
    )
    cat_id = parse_json(raw).get("id") if st in (200, 201) else None
    check("POST /api/categories -> 201", st in (200, 201) and bool(cat_id), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/categories", token=mgr_token, host=TENANT_HOST)
    check("GET /api/categories -> 200", st == 200, f"got {st}", status=st)

    if cat_id:
        st, _, raw = http_req("GET", f"/api/categories/{cat_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/categories/{id} -> 200", st == 200, f"got {st}", status=st)
        st, _, raw = http_req(
            "PUT",
            f"/api/categories/{cat_id}",
            token=mgr_token,
            host=TENANT_HOST,
            body={"name": "E2E Cat Updated", "slug": cat_slug, "parentId": None, "displayOrder": 2},
        )
        check("PUT /api/categories/{id} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/categories/{MISSING_UUID}", token=mgr_token, host=TENANT_HOST)
    check("GET /api/categories/{missing} -> 404", st == 404, f"got {st}", status=st)

    sku = f"ADM-{uuid.uuid4().hex[:6].upper()}"
    st, _, raw = http_req(
        "POST",
        "/api/products",
        token=mgr_token,
        host=TENANT_HOST,
        body={
            "sku": sku,
            "name": "Producto Admin E2E",
            "slug": f"producto-admin-{sku.lower()}",
            "description": "Prueba completa CRUD",
            "basePrice": 150000,
            "compareAtPrice": 190000,
            "featured": False,
            "categoryIds": [cat_id] if cat_id else [],
            "priceTiers": [{"tierCode": "WHOLESALE_6", "label": "Mayor 6+", "minQuantity": 6, "discountPercent": 20}],
            "variants": [{"sku": f"{sku}-M", "name": "Talla M", "attributes": {"talla": "M"}, "priceAdjustment": 0}],
        },
    )
    prod = parse_json(raw) if st in (200, 201) else {}
    prod_id = prod.get("id")
    var_id = prod.get("variants", [{}])[0].get("id") if prod.get("variants") else None
    check("POST /api/products -> 201", st in (200, 201) and bool(prod_id), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/products?page=0&size=20", token=mgr_token, host=TENANT_HOST)
    check("GET /api/products -> 200", st == 200, f"got {st}", status=st)

    st, _, raw = http_req("GET", "/api/products?sort=badField,asc", token=mgr_token, host=TENANT_HOST)
    check("GET /api/products invalid sort -> 400 (no 500)", st == 400, f"got {st} {snippet(raw)}", status=st)

    if prod_id:
        st, _, raw = http_req("GET", f"/api/products/{prod_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/products/{id} -> 200", st == 200, f"got {st}", status=st)

        st, _, raw = http_req(
            "PUT",
            f"/api/products/{prod_id}",
            token=mgr_token,
            host=TENANT_HOST,
            body={
                "name": "Producto Admin E2E Activo",
                "slug": f"producto-admin-{sku.lower()}",
                "description": "Actualizado",
                "basePrice": 155000,
                "compareAtPrice": 195000,
                "status": "ACTIVE",
                "featured": True,
                "featuredOrder": 1,
                "categoryIds": [cat_id] if cat_id else [],
                "priceTiers": [{"tierCode": "WHOLESALE_6", "label": "Mayor 6+ Rev", "minQuantity": 6, "discountPercent": 25}],
            },
        )
        check("PUT /api/products/{id} (same priceTier code) -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("PATCH", f"/api/products/{prod_id}/featured", token=mgr_token, host=TENANT_HOST, body={"featured": False})
        check("PATCH /api/products/{id}/featured -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        # Variants CRUD
        new_var_sku = f"{sku}-L"
        st, _, raw = http_req(
            "POST",
            f"/api/products/{prod_id}/variants",
            token=mgr_token,
            host=TENANT_HOST,
            body={"sku": new_var_sku, "name": "Talla L", "attributes": {"talla": "L"}, "priceAdjustment": 5000},
        )
        var_resp = parse_json(raw) if st in (200, 201) else {}
        if isinstance(var_resp, dict) and isinstance(var_resp.get("variants"), list):
            new_var_id = next((v.get("id") for v in var_resp["variants"] if v.get("sku") == new_var_sku), None)
        else:
            new_var_id = var_resp.get("id") if isinstance(var_resp, dict) else None
        check("POST /api/products/{id}/variants -> 201", st in (200, 201) and bool(new_var_id), f"got {st} {snippet(raw)}", status=st)

        if new_var_id:
            st, _, raw = http_req(
                "PUT",
                f"/api/products/{prod_id}/variants/{new_var_id}",
                token=mgr_token,
                host=TENANT_HOST,
                body={"sku": new_var_sku, "name": "Talla L Updated", "attributes": {"talla": "L"}, "priceAdjustment": 0, "status": "ACTIVE"},
            )
            check("PUT /api/products/{id}/variants/{vid} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

            st, _, raw = http_req("DELETE", f"/api/products/{prod_id}/variants/{new_var_id}", token=mgr_token, host=TENANT_HOST)
            check("DELETE /api/products/{id}/variants/{vid} -> 200/204", st in (200, 204), f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 7. Inventory / Stock (/api/stock/*)
    # =========================================================================
    print("\n7) Inventory / Stock (/api/stock/*)")
    if prod_id and var_id:
        st, _, raw = http_req(
            "POST",
            f"/api/stock/{prod_id}/adjust",
            token=mgr_token,
            host=TENANT_HOST,
            body={"variantId": var_id, "delta": 25, "notes": "E2E initial stock"},
        )
        check("POST /api/stock/{pid}/adjust -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("GET", f"/api/stock/{prod_id}?variantId={var_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/stock/{pid} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("GET", f"/api/stock/{prod_id}/summary", token=mgr_token, host=TENANT_HOST)
        check("GET /api/stock/{pid}/summary -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("GET", f"/api/stock/summary?productIds={prod_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/stock/summary?productIds=... -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req(
            "PUT",
            f"/api/stock/{prod_id}/thresholds",
            token=mgr_token,
            host=TENANT_HOST,
            body={"variantId": var_id, "reorderLevel": 5, "reorderQuantity": 20},
        )
        check("PUT /api/stock/{pid}/thresholds -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("GET", f"/api/stock/{prod_id}/movements?variantId={var_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/stock/{pid}/movements -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/stock/not-a-uuid", token=mgr_token, host=TENANT_HOST)
    check("GET /api/stock/not-a-uuid -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 8. Customers CRUD (/api/customers/*)
    # =========================================================================
    print("\n8) Customers CRUD (/api/customers/*)")
    cust_email = f"cust-{uuid.uuid4().hex[:6]}@rafaga.local"
    cust_phone_1 = f"300{uuid.uuid4().int % 10_000_000:07d}"
    cust_phone_2 = f"301{uuid.uuid4().int % 10_000_000:07d}"
    st, _, raw = http_req(
        "POST",
        "/api/customers",
        token=mgr_token,
        host=TENANT_HOST,
        body={"fullName": "Cliente E2E", "email": cust_email, "phone": cust_phone_1, "notes": "VIP"},
    )
    cust_id = parse_json(raw).get("id") if st in (200, 201) else None
    check("POST /api/customers -> 201", st in (200, 201) and bool(cust_id), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/customers?page=0&size=20", token=mgr_token, host=TENANT_HOST)
    check("GET /api/customers -> 200", st == 200, f"got {st}", status=st)

    if cust_id:
        st, _, raw = http_req("GET", f"/api/customers/{cust_id}", token=mgr_token, host=TENANT_HOST)
        check("GET /api/customers/{id} -> 200", st == 200, f"got {st}", status=st)
        st, _, raw = http_req(
            "PUT",
            f"/api/customers/{cust_id}",
            token=mgr_token,
            host=TENANT_HOST,
            body={"fullName": "Cliente E2E Editado", "email": cust_email, "phone": cust_phone_2, "notes": "VIP+"},
        )
        check("PUT /api/customers/{id} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/customers", token=mgr_token, host=TENANT_HOST, body={"fullName": "", "email": "bad-email"})
    check("POST /api/customers invalid -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 9. Authenticated Carts & Orders (/api/carts/*, /api/orders/*)
    # =========================================================================
    print("\n9) Authenticated Carts & Orders")
    st, _, raw = http_req("GET", "/api/carts/list?page=0&size=20", token=mgr_token, host=TENANT_HOST)
    check("GET /api/carts/list -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/carts/{MISSING_UUID}", token=mgr_token, host=TENANT_HOST)
    check("GET /api/carts/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    if cust_id and prod_id and var_id:
        st, _, raw = http_req("GET", f"/api/carts?customerId={cust_id}", token=mgr_token, host=TENANT_HOST)
        cart_id = parse_json(raw).get("id") if st == 200 else None
        check("GET /api/carts?customerId=... -> 200", st == 200 and bool(cart_id), f"got {st} {snippet(raw)}", status=st)

        if cart_id:
            st, _, raw = http_req("GET", f"/api/carts/{cart_id}", token=mgr_token, host=TENANT_HOST)
            check("GET /api/carts/{cartId} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req(
            "PUT",
            "/api/carts/items",
            token=mgr_token,
            host=TENANT_HOST,
            body={"customerId": cust_id, "productId": prod_id, "variantId": var_id, "quantity": 1},
        )
        cart_data = parse_json(raw) if st == 200 else {}
        cart_item_id = cart_data.get("items", [{}])[0].get("id") if cart_data.get("items") else None
        check("PUT /api/carts/items -> 200", st == 200 and bool(cart_item_id), f"got {st} {snippet(raw)}", status=st)

        if cart_item_id:
            st, _, raw = http_req("DELETE", f"/api/carts/items/{cart_item_id}?customerId={cust_id}", token=mgr_token, host=TENANT_HOST)
            check("DELETE /api/carts/items/{itemId} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        # Re-add item and test authenticated checkout
        http_req(
            "PUT",
            "/api/carts/items",
            token=mgr_token,
            host=TENANT_HOST,
            body={"customerId": cust_id, "productId": prod_id, "variantId": var_id, "quantity": 1},
        )
        st, _, raw = http_req("POST", f"/api/carts/checkout?customerId={cust_id}", token=mgr_token, host=TENANT_HOST)
        check("POST /api/carts/checkout -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        # Create a fresh cart and abandon it
        http_req("GET", f"/api/carts?customerId={cust_id}", token=mgr_token, host=TENANT_HOST)
        st, _, raw = http_req("DELETE", f"/api/carts?customerId={cust_id}", token=mgr_token, host=TENANT_HOST)
        check("DELETE /api/carts?customerId=... -> 204", st == 204, f"got {st} {snippet(raw)}", status=st)

    if cust_id and prod_id and var_id:
        st, _, raw = http_req(
            "POST",
            "/api/orders",
            token=mgr_token,
            host=TENANT_HOST,
            body={"customerId": cust_id, "lines": [{"productId": prod_id, "variantId": var_id, "quantity": 1}]},
        )
        order_id = parse_json(raw).get("id") if st in (200, 201) else None
        check("POST /api/orders -> 201", st in (200, 201) and bool(order_id), f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("GET", "/api/orders?page=0&size=20", token=mgr_token, host=TENANT_HOST)
        check("GET /api/orders -> 200", st == 200, f"got {st}", status=st)

        # analytics feature was reset by /features/sync -> verify feature gate returns 403, then enable and verify 200
        st, _, raw = http_req("GET", "/api/orders/report", token=mgr_token, host=TENANT_HOST)
        check("GET /api/orders/report (analytics disabled) -> 403", st == 403, f"got {st} {snippet(raw)}", status=st)

        http_req("PUT", f"/api/admin/tenants/{tenant_id}/features/analytics", token=super_token, body={"enabled": True})
        st, _, raw = http_req("GET", "/api/orders/report", token=mgr_token, host=TENANT_HOST)
        check("GET /api/orders/report (analytics enabled) -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        if order_id:
            st, _, raw = http_req("GET", f"/api/orders/{order_id}", token=mgr_token, host=TENANT_HOST)
            check("GET /api/orders/{id} -> 200", st == 200, f"got {st}", status=st)

            st, _, raw = http_req("PUT", f"/api/orders/{order_id}/status", token=mgr_token, host=TENANT_HOST, body={"status": "CONFIRMED"})
            check("PUT /api/orders/{id}/status CONFIRMED -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

            st, _, raw = http_req("DELETE", f"/api/orders/{order_id}", token=mgr_token, host=TENANT_HOST)
            check("DELETE /api/orders/{id} cancel -> 204/200/409", st in (200, 204, 409), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/orders", token=mgr_token, host=TENANT_HOST, body={})
    check("POST /api/orders empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 10. Media, Media Admin, Quotas & R2 CORS
    # =========================================================================
    print("\n10) Media, Media Admin, Quotas & R2 CORS")
    st, _, raw = http_req("GET", "/api/media?page=0&size=20", token=mgr_token, host=TENANT_HOST)
    check("GET /api/media -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/media/{MISSING_UUID}", token=mgr_token, host=TENANT_HOST)
    check("GET /api/media/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/media/upload/batch", token=mgr_token, host=TENANT_HOST, body={})
    check("POST /api/media/upload/batch empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/media/upload/batch/confirm", token=mgr_token, host=TENANT_HOST, body={})
    check("POST /api/media/upload/batch/confirm empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("DELETE", f"/api/media/{MISSING_UUID}", token=mgr_token, host=TENANT_HOST)
    check("DELETE /api/media/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/media/{MISSING_UUID}/cancel-deletion", token=mgr_token, host=TENANT_HOST)
    check("POST /api/media/{missing}/cancel-deletion -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    if prod_id:
        st, _, raw = http_req("GET", f"/api/media/products/{prod_id}/images", token=mgr_token, host=TENANT_HOST)
        check("GET /api/media/products/{pid}/images -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("POST", f"/api/media/products/{prod_id}/images", token=mgr_token, host=TENANT_HOST, body={})
        check("POST /api/media/products/{pid}/images empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("POST", f"/api/media/products/{prod_id}/images/batch", token=mgr_token, host=TENANT_HOST, body={})
        check("POST /api/media/products/{pid}/images/batch empty -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("PUT", f"/api/media/products/{prod_id}/images/order", token=mgr_token, host=TENANT_HOST, body={"imageIds": []})
        check("PUT /api/media/products/{pid}/images/order -> 200/400", st in (200, 400), f"got {st} {snippet(raw)}", status=st)

        st, _, raw = http_req("DELETE", f"/api/media/products/{prod_id}/images/{MISSING_UUID}", token=mgr_token, host=TENANT_HOST)
        check("DELETE /api/media/products/{pid}/images/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/media/branding/INVALID_TYPE/upload", token=mgr_token, host=TENANT_HOST, body={})
    check("POST /api/media/branding/INVALID/upload -> 400", st == 400, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("DELETE", "/api/media/branding/LOGO", token=mgr_token, host=TENANT_HOST)
    check("DELETE /api/media/branding/LOGO -> 200/204/404", st in (200, 204, 404), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/media/overview", token=super_token)
    check("GET /api/admin/media/overview -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/media/summary", token=super_token)
    check("GET /api/admin/tenants/{id}/media/summary -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/tenants/{tenant_id}/media-quota", token=super_token)
    check("GET /api/admin/tenants/{id}/media-quota -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        f"/api/admin/tenants/{tenant_id}/media-quota",
        token=super_token,
        body={"maxStorageBytes": 1073741824, "maxFileSizeBytes": 10485760},
    )
    check("PUT /api/admin/tenants/{id}/media-quota -> 200/400", st in (200, 400), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/media/r2-cors/revisions", token=super_token)
    check("GET /api/admin/media/r2-cors/revisions -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/admin/media/r2-cors/rollback", token=super_token, body={})
    check("POST /api/admin/media/r2-cors/rollback empty -> 400/404/409", st in (400, 404, 409), f"got {st} {snippet(raw)}", status=st)

    # =========================================================================
    # 11. Billing Admin, Scheduler & Webhooks
    # =========================================================================
    print("\n11) Billing Admin, Scheduler & Webhooks")
    st, _, raw = http_req("GET", "/api/admin/billing/settings", token=super_token)
    billing_settings = parse_json(raw) if st == 200 else {}
    check("GET /api/admin/billing/settings -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    if billing_settings:
        st, _, raw = http_req("PUT", "/api/admin/billing/settings", token=super_token, body=billing_settings)
        check("PUT /api/admin/billing/settings -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/billing/profiles", token=super_token)
    check("GET /api/admin/billing/profiles -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "PUT",
        f"/api/admin/billing/profiles/{tenant_id}",
        token=super_token,
        body={
            "billingEmail": "billing@rafaga.local",
            "developmentTotalCop": 499000,
            "developmentFirstCop": 124750,
            "developmentSecondCop": 374250,
            "monthlyAmountCop": 119900,
            "notes": "E2E billing profile",
        },
    )
    check("PUT /api/admin/billing/profiles/{tid} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/billing/profiles/{tenant_id}", token=super_token)
    check("GET /api/admin/billing/profiles/{tid} -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req(
        "POST",
        f"/api/admin/billing/profiles/{tenant_id}/subscription/activate",
        token=super_token,
        body={"monthlyAmountCop": 119900, "firstBillingDate": "2027-01-15", "billingDayOfMonth": 15},
    )
    check("POST billing subscription/activate -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/billing/profiles/{tenant_id}/subscription/deactivate", token=super_token)
    check("POST billing subscription/deactivate -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/billing/charges", token=super_token)
    check("GET /api/admin/billing/charges -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/billing/charges/{MISSING_UUID}", token=super_token)
    check("GET /api/admin/billing/charges/{missing} -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/billing/charges/{MISSING_UUID}/resend", token=super_token)
    check("POST /api/admin/billing/charges/{missing}/resend -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", f"/api/admin/billing/charges/{MISSING_UUID}/cancel", token=super_token, body={"reason": "E2E"})
    check("POST /api/admin/billing/charges/{missing}/cancel -> 404", st == 404, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", "/api/admin/billing/payments", token=super_token)
    check("GET /api/admin/billing/payments (no filters) -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("GET", f"/api/admin/billing/payments?tenantId={tenant_id}&from=2026-01-01&to=2027-12-31", token=super_token)
    check("GET /api/admin/billing/payments (with filters) -> 200", st == 200, f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/internal/billing/scheduler/run")
    check("POST /api/internal/billing/scheduler/run unauth -> 401/403", st in (401, 403), f"got {st} {snippet(raw)}", status=st)

    st, _, raw = http_req("POST", "/api/public/webhooks/billing/unknown-provider", body={})
    check("POST /api/public/webhooks/billing/unknown -> 400/401/404", st in (400, 401, 404), f"got {st} {snippet(raw)}", status=st)

    # Cleanup temporary product & customer & category (tests DELETE endpoints too!)
    print("\n12) Cleanup DELETE Endpoints")
    if prod_id:
        st, _, raw = http_req("DELETE", f"/api/products/{prod_id}", token=mgr_token, host=TENANT_HOST)
        check("DELETE /api/products/{id} -> 200/204/409", st in (200, 204, 409), f"got {st} {snippet(raw)}", status=st)
    if cust_id:
        st, _, raw = http_req("DELETE", f"/api/customers/{cust_id}", token=mgr_token, host=TENANT_HOST)
        check("DELETE /api/customers/{id} -> 200/204/409", st in (200, 204, 409), f"got {st} {snippet(raw)}", status=st)
    if cat_id:
        st, _, raw = http_req("DELETE", f"/api/categories/{cat_id}", token=mgr_token, host=TENANT_HOST)
        check("DELETE /api/categories/{id} -> 200/204/409", st in (200, 204, 409), f"got {st} {snippet(raw)}", status=st)

    print("\n" + "=" * 68)
    print(f"Total platform/admin E2E checks executed: {TOTAL_CHECKS}")
    if SERVER_500S:
        print(f"CRITICAL — {len(SERVER_500S)} HTTP 500 BUG(S) FOUND:")
        for s in SERVER_500S:
            print(f"  - {s}")
    if FAILURES:
        print(f"PLATFORM/ADMIN E2E FAILED ({len(FAILURES)} failures):")
        for f in FAILURES:
            print(f"  - {f}")
        return 1
    print("ALL PLATFORM & ADMIN E2E CHECKS PASSED (0 failures, 0 HTTP 500s)!")
    return 0


if __name__ == "__main__":
    sys.exit(main())
