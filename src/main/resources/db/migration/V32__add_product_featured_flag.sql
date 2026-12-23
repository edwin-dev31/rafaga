-- Add featured flag to products so tenants can highlight curated items in the storefront.
ALTER TABLE products
    ADD COLUMN featured BOOLEAN NOT NULL DEFAULT FALSE;

CREATE INDEX idx_products_tenant_featured
    ON products (tenant_id, status, featured);
