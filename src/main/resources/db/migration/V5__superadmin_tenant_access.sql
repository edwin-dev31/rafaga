-- V5__superadmin_tenant_access.sql
-- Per-tenant SUPER_ADMIN ownership and explicit delegated maintenance ACL.
-- Platform-scoped tables (no tenant RLS).

ALTER TABLE tenants
    ADD COLUMN owner_super_admin_keycloak_id VARCHAR(255);

CREATE INDEX idx_tenants_owner_super_admin
    ON tenants (owner_super_admin_keycloak_id)
    WHERE owner_super_admin_keycloak_id IS NOT NULL;

CREATE TABLE tenant_super_admin_access (
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    super_admin_keycloak_id VARCHAR(255) NOT NULL,
    granted_by_keycloak_id VARCHAR(255) NOT NULL,
    granted_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, super_admin_keycloak_id)
);

CREATE INDEX idx_tenant_super_admin_access_actor
    ON tenant_super_admin_access (super_admin_keycloak_id);
