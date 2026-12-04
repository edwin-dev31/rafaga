ALTER TABLE customers
    ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMP WITH TIME ZONE;

CREATE INDEX IF NOT EXISTS idx_customers_tenant_deleted
    ON customers (tenant_id, deleted_at);

CREATE TABLE IF NOT EXISTS tenant_settings (
    tenant_id VARCHAR(36) PRIMARY KEY REFERENCES tenants (id),
    display_name VARCHAR(150),
    currency VARCHAR(3) NOT NULL DEFAULT 'COP',
    timezone VARCHAR(64) NOT NULL DEFAULT 'America/Bogota',
    contact_email VARCHAR(255),
    contact_phone VARCHAR(50),
    whatsapp_number VARCHAR(50),
    address VARCHAR(500),
    primary_color VARCHAR(7),
    accent_color VARCHAR(7),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);
