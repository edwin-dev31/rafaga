-- R__seed_demo.sql
-- Development-only idempotent demo tenant and sample catalog seed.

INSERT INTO tenants (
    id,
    name,
    deployment_mode,
    database_config_id,
    plan_id,
    status,
    created_at,
    updated_at
)
VALUES (
    'tenant-demo',
    'Rafaga Demo Store',
    'SHARED_DB',
    NULL,
    'starter',
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
)
ON CONFLICT (id) DO NOTHING;

INSERT INTO tenant_domains (
    tenant_id,
    domain,
    domain_status,
    target_id,
    directory_version,
    activated_at,
    operation_state
)
VALUES (
    'tenant-demo',
    'demo.rafaga.test',
    'ACTIVE',
    'shared-pool',
    1,
    CURRENT_TIMESTAMP,
    'SUCCEEDED'
)
ON CONFLICT (tenant_id, domain) DO NOTHING;

UPDATE tenant_directory_state
SET current_version = 1,
    updated_at = CURRENT_TIMESTAMP
WHERE singleton_id = 1
  AND current_version = 0
  AND EXISTS (SELECT 1 FROM tenant_domains WHERE directory_version = 1);

INSERT INTO tenant_feature_flags (id, tenant_id, feature_name, enabled, effective_from, effective_until)
VALUES
    ('feature-demo-catalog', 'tenant-demo', 'catalog', TRUE, CURRENT_TIMESTAMP, NULL),
    ('feature-demo-inventory', 'tenant-demo', 'inventory', TRUE, CURRENT_TIMESTAMP, NULL),
    ('feature-demo-orders', 'tenant-demo', 'orders', TRUE, CURRENT_TIMESTAMP, NULL),
    ('feature-demo-analytics', 'tenant-demo', 'analytics', FALSE, CURRENT_TIMESTAMP, NULL)
ON CONFLICT (tenant_id, feature_name) DO NOTHING;

INSERT INTO tenant_plan_limits (
    tenant_id,
    plan_id,
    max_products,
    max_assets,
    max_storage_bytes,
    max_admin_users,
    max_domains,
    updated_at
)
VALUES (
    'tenant-demo',
    'starter',
    100,
    500,
    1073741824,
    1,
    1,
    CURRENT_TIMESTAMP
)
ON CONFLICT (tenant_id) DO NOTHING;

INSERT INTO categories (id, tenant_id, name, slug, parent_id, display_order)
VALUES (
    '10000000-0000-0000-0000-000000000001',
    'tenant-demo',
    'Featured',
    'featured',
    NULL,
    0
)
ON CONFLICT (tenant_id, slug) DO NOTHING;

INSERT INTO products (
    id,
    tenant_id,
    sku,
    name,
    slug,
    description,
    base_price,
    status,
    created_at,
    updated_at
)
VALUES (
    '20000000-0000-0000-0000-000000000001',
    'tenant-demo',
    'DEMO-TEE',
    'Rafaga Demo T-Shirt',
    'rafaga-demo-t-shirt',
    'Development-only sample catalog item.',
    25.00,
    'ACTIVE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
)
ON CONFLICT (tenant_id, sku) DO NOTHING;

INSERT INTO product_categories (product_id, category_id)
SELECT '20000000-0000-0000-0000-000000000001', '10000000-0000-0000-0000-000000000001'
WHERE EXISTS (
    SELECT 1 FROM products WHERE id = '20000000-0000-0000-0000-000000000001' AND tenant_id = 'tenant-demo'
)
AND EXISTS (
    SELECT 1 FROM categories WHERE id = '10000000-0000-0000-0000-000000000001' AND tenant_id = 'tenant-demo'
)
ON CONFLICT DO NOTHING;
