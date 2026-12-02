-- Track why a tenant domain was suspended so tenant reactivation only restores
-- domains suspended due to tenant deactivation (not manually suspended domains).
ALTER TABLE tenant_domains ADD COLUMN suspension_reason VARCHAR(32);

-- Remove duplicate index already covered by uk_tenant_domains_domain UNIQUE (domain).
DROP INDEX IF EXISTS idx_tenant_domains_domain;

-- Prevent orphaned domain operation logs when a domain is removed.
ALTER TABLE tenant_domain_operations
    ADD CONSTRAINT fk_tenant_domain_operations_domain
        FOREIGN KEY (tenant_id, domain)
        REFERENCES tenant_domains (tenant_id, domain) ON DELETE CASCADE;

-- Enforce monetary line-total invariants that never change.
ALTER TABLE order_lines
    ADD CONSTRAINT ck_order_lines_line_total CHECK (line_total = quantity * unit_price);

ALTER TABLE cart_items
    ADD CONSTRAINT ck_cart_items_line_total CHECK (line_total = quantity * unit_price);

-- Add missing performance indexes for scheduled cleanup jobs and order reporting.
CREATE INDEX IF NOT EXISTS idx_stock_reservations_active_expiry
    ON stock_reservations (tenant_id, expires_at)
    WHERE status = 'ACTIVE' AND expires_at IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_media_assets_failed_staging
    ON media_assets (tenant_id, upload_expires_at)
    WHERE status = 'FAILED' AND upload_key IS NOT NULL;

CREATE INDEX IF NOT EXISTS idx_orders_tenant_status_created
    ON orders (tenant_id, status, created_at);
