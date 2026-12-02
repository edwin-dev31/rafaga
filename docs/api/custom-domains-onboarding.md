# Custom Store Domains Onboarding Guide

Developer guide for onboarding a new store with a custom domain on Ráfaga (`edge.rafaga.app`).

## One-Time vs. Per-Store Scope

| Frequency | Owner | What is done |
| --- | --- | --- |
| **Once (platform setup)** | Infra / Platform Admin | `edge.rafaga.app` DNS, Cloudflare for SaaS + Fallback Origin, Cloudflare API token, `RAFAGA_CLOUDFLARE_*` env vars, and proxy `trustedIPs`. See `infra/docs/cloudflare-saas-setup.md`. |
| **Every new store with a custom domain** | Developer + Domain Owner | Steps 1–5 below (API request + 3 DNS records on the client's domain). |

---

## Checklist: Adding a New Store with a Custom Domain

Do these 5 steps **for every new store** that uses a custom domain:

1. **Create the tenant** (if it does not exist yet) via `POST /api/admin/tenants`.
2. **Request the custom domain** via `POST /api/admin/tenants/{tenantId}/domains`.
3. **Collect the two `TXT` verification records** (one from the API, one from Cloudflare Custom Hostnames).
4. **Add 3 DNS records** on the client's domain (`1 CNAME` + `2 TXT`).
5. **Verify activation** (`ACTIVE` status + `200 OK` on `/api/storefront/products`).

---

### Step 1: Request the custom domain via API

Call `POST /api/admin/tenants/{tenantId}/domains` with a `SUPER_ADMIN` JWT:

```bash
curl -X POST "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "hostname": "shop.clientdomain.com",
    "frontendOrigin": "https://shop.clientdomain.com"
  }'
```

The domain starts in `REQUESTED`. Within ~15–30 seconds, the backend automatically calls the Cloudflare API to create the Custom Hostname with `"method": "txt"` SSL validation.

> **Plan limit note:** The `starter` plan defaults to `maxDomains = 1`. If the tenant already has a domain, either remove it first (`DELETE /api/admin/tenants/<TENANT_ID>/domains/<OLD_DOMAIN>`) or raise the limit (`PUT /api/admin/tenants/<TENANT_ID>/limits` with `{"maxDomains": 5}`).

---

### Step 2: Collect the two required `TXT` records

Because the backend provisions Cloudflare Custom Hostnames using `TXT` validation for both ownership and SSL, **two separate `TXT` records are required**:

#### TXT #1 — Hostname Ownership (from the Backend API)

Poll the domain status after ~15–30 seconds:

```bash
curl "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains/shop.clientdomain.com" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>"
```

Example response:

```json
{
  "tenantId": "4a5f9aac-8d66-480f-a330-93ac04691fdb",
  "hostname": "shop.clientdomain.com",
  "status": "OWNERSHIP_PENDING",
  "frontendOrigin": "https://shop.clientdomain.com",
  "ownershipVerificationName": "_cf-custom-hostname.shop.clientdomain.com",
  "ownershipVerificationValue": "15251413-5a5c-404e-915f-60c0d8e5eef2",
  "failureReason": null,
  "nextAction": "ADD_OWNERSHIP_TXT_RECORD"
}
```

- **`Name`** ← `ownershipVerificationName` (e.g. `_cf-custom-hostname.shop.clientdomain.com`; in Cloudflare DNS you can paste the full name or just the prefix `_cf-custom-hostname.shop`).
- **`Content`** ← `ownershipVerificationValue` (unique UUID proving domain ownership).

#### TXT #2 — SSL Certificate Validation (from Cloudflare Dashboard)

1. Open Cloudflare → **`rafaga.app` → SSL/TLS → Custom Hostnames**.
2. Click the **`>`** arrow next to `shop.clientdomain.com`.
3. Under **Certificate validation (TXT)**, copy:
   - **`Name`** ← **Certificate validation TXT Name** (typically `_acme-challenge.shop.clientdomain.com`, or prefix `_acme-challenge.shop`).
   - **`Content`** ← **Certificate validation TXT Value**.

---

### Step 3: Add the 3 DNS records on the client's domain (Cloudflare example)

In the client's Cloudflare zone (`clientdomain.com` → **DNS → Records**), add all **3 records**:

| Type | Name | Content / Target | Proxy status | Purpose |
| --- | --- | --- | --- | --- |
| `CNAME` | `shop` *(or `@` for apex)* | `edge.rafaga.app` | **DNS only (grey cloud)** | Routes traffic to Ráfaga Edge |
| `TXT` | `_cf-custom-hostname.shop` *(or `_cf-custom-hostname` for apex)* | `<ownershipVerificationValue>` | **DNS only** | Proves domain ownership |
| `TXT` | `_acme-challenge.shop` *(or `_acme-challenge` for apex)* | `<certificateValidationTxtValue>` | **DNS only** | Issues TLS/HTTPS certificate |

**Important rules when the client uses Cloudflare:**
- The `CNAME` **must be DNS only (grey cloud)** because `edge.rafaga.app` is already proxied via Cloudflare for SaaS. Leaving it orange-clouded causes `1014 CNAME Cross-User Banned`.
- If binding an apex domain (`@`), delete any existing `A` or `AAAA` record on `@` first.
- Neither `TXT` record affects traffic; both are purely for Cloudflare verification and TLS issuance.

#### Equivalent BIND snippet (Cloudflare **DNS → Import**)

```bind
;; CNAME Records
shop.clientdomain.com.	1	IN	CNAME	edge.rafaga.app. ; cf_tags=cf-proxied:false

;; TXT Records
_cf-custom-hostname.shop.clientdomain.com.	1	IN	TXT	"<ownershipVerificationValue>"
_acme-challenge.shop.clientdomain.com.	1	IN	TXT	"<certificateValidationTxtValue>"
```

---

### Step 4: Automatic activation & verification

1. Within 1–2 minutes, Cloudflare validates both `TXT` records and marks both **Hostname status** and **Certificate status** as **`Active`**.
2. The backend transitions the domain through `OWNERSHIP_PENDING` → `CERTIFICATE_PENDING` → **`ACTIVE`** and synchronizes R2 CORS origins.
3. The gateway (`edge.rafaga.app`) automatically publishes the route within ~10 seconds.
4. Verify end-to-end routing:

```bash
curl -i https://shop.clientdomain.com/api/storefront/products
```

If provisioning fails due to a DNS propagation timeout, retry with:

```bash
curl -X POST "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains/shop.clientdomain.com/retry" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>"
```
