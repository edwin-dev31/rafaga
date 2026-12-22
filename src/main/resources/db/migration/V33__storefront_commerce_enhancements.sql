-- Storefront commerce enhancements:
-- 1) Social media links on tenant_settings
-- 2) Friendly SEO slugs, compare_at_price (discounts), and featured_order on products
-- 3) Abstract multi-tier pricing (product_price_tiers) with tenant RLS

ALTER TABLE tenant_settings
    ADD COLUMN instagram_url VARCHAR(255),
    ADD COLUMN facebook_url VARCHAR(255),
    ADD COLUMN tiktok_url VARCHAR(255);

ALTER TABLE products
    ADD COLUMN slug VARCHAR(220),
    ADD COLUMN compare_at_price NUMERIC(19, 2),
    ADD COLUMN featured_order INTEGER;

UPDATE products
SET slug = LOWER(REGEXP_REPLACE(TRIM(name), '[^a-zA-Z0-9]+', '-', 'g')) || '-' || SUBSTRING(CAST(id AS VARCHAR(36)), 1, 8)
WHERE slug IS NULL;

ALTER TABLE products
    ALTER COLUMN slug SET NOT NULL;

ALTER TABLE products
    ADD CONSTRAINT uk_products_tenant_slug UNIQUE (tenant_id, slug);

CREATE INDEX idx_products_tenant_price
    ON products (tenant_id, status, base_price);

CREATE TABLE product_price_tiers (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL,
    product_id UUID NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    tier_code VARCHAR(50) NOT NULL,
    label VARCHAR(120) NOT NULL,
    min_quantity INTEGER NOT NULL CHECK (min_quantity >= 1),
    unit_price NUMERIC(19, 2),
    discount_percent NUMERIC(5, 2),
    CONSTRAINT uk_product_price_tiers_code UNIQUE (product_id, tier_code),
    CONSTRAINT chk_price_tier_value CHECK (
        (unit_price IS NOT NULL AND unit_price >= 0)
        OR (discount_percent IS NOT NULL AND discount_percent > 0 AND discount_percent <= 100)
    )
);

CREATE INDEX idx_product_price_tiers_product
    ON product_price_tiers (tenant_id, product_id, min_quantity);

SELECT enforce_tenant_row_level_security('product_price_tiers');
