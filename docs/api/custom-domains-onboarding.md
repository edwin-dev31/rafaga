# Custom Store Domains Onboarding Guide

Developer guide for onboarding a new store with a custom domain on Ráfaga (`edge.rafaga.app`).

## One-Time vs. Per-Store Scope

| Frequency | Owner | What is done |
| --- | --- | --- |
| **Once (platform setup)** | Infra / Platform Admin | `edge.rafaga.app` DNS, Cloudflare for SaaS + Fallback Origin, Cloudflare API token, `RAFAGA_CLOUDFLARE_*` env vars, and proxy `trustedIPs`. See `infra/docs/cloudflare-saas-setup.md`. |
| **Every new store with a custom domain** | Developer + Domain Owner | Steps 1–5 below (API request + 3 DNS records on the client's domain). |

---

## Custom Domain (`hostname`) vs. Frontend Origin (`frontendOrigin`)

Every active store domain in Ráfaga has **two distinct addresses** with different roles:

| Aspect | Custom Domain (`hostname`) | Frontend Origin (`frontendOrigin`) |
| --- | --- | --- |
| **What it is** | The public domain shoppers type in their browser. | The internal/technical HTTPS URL where the store's frontend app is actually hosted (Coolify/VPS, Cloudflare Pages, Vercel, etc.). |
| **Example** | `clientdomain.com` | `https://shop-origin.rafaga.app` or `https://client-shop.pages.dev` |
| **Format** | Bare hostname only (no `https://`, no path, no `*`). | Explicit absolute HTTPS origin (`https://<host>`, no path, no query, no `*`). |
| **Used by Cloudflare for SaaS** | Yes - provisioned as a Custom Hostname with TLS certificate (`CNAME → edge.rafaga.app` + 2 `TXT` records). | No - it is not a Cloudflare for SaaS Custom Hostname. |
| **Used by Ráfaga Gateway (Traefik)** | Matches incoming requests via `Host(\`<hostname>\`)`. Routes `/api/*` to the Ráfaga backend (`passHostHeader: true`) so `TenantContextFilter` resolves the tenant. | Upstream target for all non-`/api` UI routes (`passHostHeader: false`), forwarding HTML/CSS/JS requests to the hosted storefront. |
| **Used by Backend** | Identifies the tenant on every `/api/*` request and enforces `maxDomains` plan limits. | Required before a domain can transition to `ACTIVE`; also collected by `R2CorsSyncService` for active domains. |
| **DNS rule** | Client points `CNAME → edge.rafaga.app` (**DNS only / grey cloud** if the client uses Cloudflare). Do **not** bind this domain in Coolify. | Assigned in Coolify/hosting provider. If managed in Cloudflare DNS, keep it **DNS only / grey cloud** to avoid a Cloudflare double-hop (**Error 1000**). |

### How traffic flows

```text
Shopper browser
  │  https://clientdomain.com  (Custom Domain / hostname)
  ▼
Cloudflare for SaaS (CNAME → edge.rafaga.app, TLS termination)
  ▼
Ráfaga Gateway (Traefik)
  ├── /api/*  ──► Ráfaga Backend (passHostHeader: true  → resolves tenant by Host)
  └── /*      ──► frontendOrigin (passHostHeader: false → e.g. https://shop-origin.rafaga.app)
```

> **Never set `frontendOrigin` to `https://<hostname>`** when `<hostname>` points to `edge.rafaga.app`. Traefik would forward UI requests back to itself, creating an infinite proxy loop. Always point `frontendOrigin` to the actual hosting origin of the storefront container/deployment.

---

## Checklist: Adding a New Store with a Custom Domain

Do these 4 steps **for every new store** that uses a custom domain:

1. **Create the tenant with its custom domain** via `POST /api/admin/tenants` (the initial domain starts in `REQUESTED` and automatically triggers Cloudflare Custom Hostname creation within ~15–30s) and set its `frontendOrigin` via `PUT /api/admin/tenants/{tenantId}/domains/{domain}/configuration` *(the admin dashboard's **Nueva tienda** modal runs both calls automatically)*.
   - *(To add an **additional** custom domain to an **existing** tenant later, use `POST /api/admin/tenants/{tenantId}/domains`.)*
2. **Collect the two `TXT` verification records** (one from the API, one from Cloudflare Custom Hostnames).
3. **Add 3 DNS records** on the client's domain (`1 CNAME` + `2 TXT`).
4. **Verify activation** (`ACTIVE` status + `200 OK` on `/api/storefront/products`).

---

### Step 1: Create the store (or request an additional domain) via API

#### Option A — New store (single onboarding flow)

Create the tenant with its public custom domain using a `SUPER_ADMIN` JWT:

```bash
curl -X POST "https://api.rafaga.app/api/admin/tenants" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Client Store",
    "domains": ["clientdomain.com"],
    "deploymentMode": "SHARED_DB",
    "planId": "starter"
  }'
```

Then configure the storefront origin for that domain (the admin dashboard does this automatically when **Origen del storefront** is filled in):

```bash
curl -X PUT "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains/clientdomain.com/configuration" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "frontendOrigin": "https://shop-origin.rafaga.app"
  }'
```

#### Option B — Additional custom domain on an existing store

To attach another custom domain to an already-existing tenant, call `POST /api/admin/tenants/{tenantId}/domains`:

```bash
curl -X POST "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "hostname": "clientdomain.com",
    "frontendOrigin": "https://shop-origin.rafaga.app"
  }'
```

In both options, the domain starts in `REQUESTED`. Within ~15–30 seconds, the backend automatically calls the Cloudflare API to create the Custom Hostname with `"method": "txt"` SSL validation.

> **Plan limit note:** The `starter` plan defaults to `maxDomains = 1`. If an existing tenant already has a domain and you want to add another via Option B, either remove the old one first (`DELETE /api/admin/tenants/<TENANT_ID>/domains/<OLD_DOMAIN>`) or raise the limit (`PUT /api/admin/tenants/<TENANT_ID>/limits` with `{"maxDomains": 5}`).

---

### Step 2: Collect the two required `TXT` records

Because the backend provisions Cloudflare Custom Hostnames using `TXT` validation for both ownership and SSL, **two separate `TXT` records are required**:

#### TXT #1 - Hostname Ownership (from the Backend API)

Poll the domain status after ~15–30 seconds:

```bash
curl "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains/clientdomain.com" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>"
```

Example response:

```json
{
  "tenantId": "4a5f9aac-8d66-480f-a330-93ac04691fdb",
  "hostname": "clientdomain.com",
  "status": "OWNERSHIP_PENDING",
  "frontendOrigin": "https://shop-origin.rafaga.app",
  "ownershipVerificationName": "_cf-custom-hostname.clientdomain.com",
  "ownershipVerificationValue": "15251413-5a5c-404e-915f-60c0d8e5eef2",
  "failureReason": null,
  "nextAction": "ADD_OWNERSHIP_TXT_RECORD"
}
```

- **`Name`** ← `ownershipVerificationName` (e.g. `_cf-custom-hostname.clientdomain.com`; in Cloudflare DNS you can paste the full name or just the prefix `_cf-custom-hostname`).
- **`Content`** ← `ownershipVerificationValue` (unique UUID proving domain ownership).

#### TXT #2 - SSL Certificate Validation (from Cloudflare Dashboard)

1. Open Cloudflare → **`rafaga.app` → SSL/TLS → Custom Hostnames**.
2. Click the **`>`** arrow next to `clientdomain.com`.
3. Under **Certificate validation (TXT)**, copy:
   - **`Name`** ← **Certificate validation TXT Name** (typically `_acme-challenge.clientdomain.com`, or prefix `_acme-challenge`).
   - **`Content`** ← **Certificate validation TXT Value**.

---

### Step 3: Add the 3 DNS records on the client's domain (Cloudflare example)

In the client's Cloudflare zone (`clientdomain.com` → **DNS → Records**), add all **3 records**:

| Type | Name | Content / Target | Proxy status | Purpose |
| --- | --- | --- | --- | --- |
| `CNAME` | `@` *(or `shop` for a subdomain)* | `edge.rafaga.app` | **DNS only (grey cloud)** | Routes traffic to Ráfaga Edge |
| `TXT` | `_cf-custom-hostname` *(or `_cf-custom-hostname.shop` for a subdomain)* | `<ownershipVerificationValue>` | **DNS only** | Proves domain ownership |
| `TXT` | `_acme-challenge` *(or `_acme-challenge.shop` for a subdomain)* | `<certificateValidationTxtValue>` | **DNS only** | Issues TLS/HTTPS certificate |

**Important rules when the client uses Cloudflare:**
- The `CNAME` **must be DNS only (grey cloud)** because `edge.rafaga.app` is already proxied via Cloudflare for SaaS. Leaving it orange-clouded causes `1014 CNAME Cross-User Banned`.
- Since this binds an apex domain (`@`), delete any existing `A` or `AAAA` record on `@` first (Cloudflare applies CNAME flattening automatically).
- Neither `TXT` record affects traffic; both are purely for Cloudflare verification and TLS issuance.

#### Equivalent BIND snippet (Cloudflare **DNS → Import**)

```bind
;; CNAME Records
clientdomain.com.	1	IN	CNAME	edge.rafaga.app. ; cf_tags=cf-proxied:false

;; TXT Records
_cf-custom-hostname.clientdomain.com.	1	IN	TXT	"<ownershipVerificationValue>"
_acme-challenge.clientdomain.com.	1	IN	TXT	"<certificateValidationTxtValue>"
```

---

### Step 4: Automatic activation & verification

1. Within 1–2 minutes, Cloudflare validates both `TXT` records and marks both **Hostname status** and **Certificate status** as **`Active`**.
2. The backend transitions the domain through `OWNERSHIP_PENDING` → `CERTIFICATE_PENDING` → **`ACTIVE`** and synchronizes R2 CORS origins.
3. The gateway (`edge.rafaga.app`) automatically publishes the route within ~10 seconds.
4. Verify end-to-end routing:

```bash
curl -i https://clientdomain.com/api/storefront/products
```

If provisioning fails due to a DNS propagation timeout, retry with:

```bash
curl -X POST "https://api.rafaga.app/api/admin/tenants/<TENANT_ID>/domains/clientdomain.com/retry" \
  -H "Authorization: Bearer <SUPER_ADMIN_JWT>"
```
