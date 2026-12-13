import http from "k6/http";
import { check } from "k6";
import { Counter, Trend } from "k6/metrics";

/**
 * CI Performance Regression Smoke Test (k6)
 *
 * Runs against a freshly started backend + PostgreSQL + Redis instance in GitHub Actions
 * to catch latency regressions (e.g., accidental cache bypass, N+1 queries, or pool contention)
 * before merging pull requests into main.
 */

const BASE_URL = (__ENV.BASE_URL || "http://127.0.0.1:3117").replace(/\/+$/, "");
const VUS = Number(__ENV.VUS || 15);
const DURATION = __ENV.DURATION || "20s";
const P95_THRESHOLD_MS = Number(__ENV.P95_THRESHOLD_MS || 150);
const P99_THRESHOLD_MS = Number(__ENV.P99_THRESHOLD_MS || 350);

const catalogListDuration = new Trend("ep_catalog_list_duration", true);
const productDetailDuration = new Trend("ep_product_detail_duration", true);
const categoriesDuration = new Trend("ep_categories_duration", true);
const settingsDuration = new Trend("ep_settings_duration", true);
const brandingDuration = new Trend("ep_branding_duration", true);
const unexpectedErrors = new Counter("unexpected_errors");

export const options = {
  vus: VUS,
  duration: DURATION,
  summaryTrendStats: ["avg", "min", "med", "p(90)", "p(95)", "p(99)", "max"],
  thresholds: {
    http_req_failed: ["rate<0.01"],
    http_req_duration: [`p(95)<${P95_THRESHOLD_MS}`, `p(99)<${P99_THRESHOLD_MS}`],
    unexpected_errors: ["count==0"],
  },
};

export function setup() {
  // Warm Redis caches once before measuring steady-state latency
  const listRes = http.get(`${BASE_URL}/api/storefront/products?page=0&size=20`);
  http.get(`${BASE_URL}/api/storefront/categories`);
  http.get(`${BASE_URL}/api/storefront/settings`);
  http.get(`${BASE_URL}/api/storefront/branding`);

  let productId = "";
  if (listRes.status === 200) {
    try {
      const body = listRes.json();
      const items = Array.isArray(body?.content) ? body.content : [];
      if (items.length > 0 && items[0].id) {
        productId = items[0].id;
        http.get(`${BASE_URL}/api/storefront/products/${productId}`);
      }
    } catch {
      // Proceed without product detail probe if catalog is empty
    }
  }

  return { productId };
}

function record(res, metric, label) {
  metric.add(res.timings.duration);
  const ok = check(res, {
    [`${label}: status 200`]: (r) => r.status === 200,
  });
  if (!ok) {
    unexpectedErrors.add(1);
  }
}

export default function (data) {
  record(
    http.get(`${BASE_URL}/api/storefront/products?page=0&size=20`, {
      tags: { endpoint: "products_list" },
    }),
    catalogListDuration,
    "GET /api/storefront/products",
  );

  if (data.productId) {
    record(
      http.get(`${BASE_URL}/api/storefront/products/${data.productId}`, {
        tags: { endpoint: "product_detail" },
      }),
      productDetailDuration,
      "GET /api/storefront/products/:id",
    );
  }

  record(
    http.get(`${BASE_URL}/api/storefront/categories`, {
      tags: { endpoint: "categories" },
    }),
    categoriesDuration,
    "GET /api/storefront/categories",
  );

  record(
    http.get(`${BASE_URL}/api/storefront/settings`, {
      tags: { endpoint: "settings" },
    }),
    settingsDuration,
    "GET /api/storefront/settings",
  );

  record(
    http.get(`${BASE_URL}/api/storefront/branding`, {
      tags: { endpoint: "branding" },
    }),
    brandingDuration,
    "GET /api/storefront/branding",
  );
}
