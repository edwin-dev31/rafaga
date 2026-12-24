-- V1__create_platform_tenant_and_identity.sql
-- Consolidated platform infrastructure, tenant management, routing control plane, settings, and identity schema.

-- 1. Spring Modulith 2.1.1 JPA event-publication registry (platform-scoped, no RLS)
CREATE TABLE event_publication (
    id UUID NOT NULL,
    publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
    listener_id VARCHAR(255) NOT NULL,
    serialized_event VARCHAR(255) NOT NULL,
    event_type VARCHAR(255) NOT NULL,
    completion_date TIMESTAMP WITH TIME ZONE,
    last_resubmission_date TIMESTAMP WITH TIME ZONE,
    completion_attempts INTEGER NOT NULL,
    status VARCHAR(255),
    CONSTRAINT pk_event_publication PRIMARY KEY (id)
);

CREATE INDEX idx_event_publication_completion_date
    ON event_publication (completion_date);

CREATE TABLE event_publication_archive (
    id UUID NOT NULL,
    publication_date TIMESTAMP WITH TIME ZONE NOT NULL,
    listener_id VARCHAR(255) NOT NULL,
    serialized_event VARCHAR(255) NOT NULL,
    event_type VARCHAR(255) NOT NULL,
    completion_date TIMESTAMP WITH TIME ZONE,
    last_resubmission_date TIMESTAMP WITH TIME ZONE,
    completion_attempts INTEGER NOT NULL,
    status VARCHAR(255),
    CONSTRAINT pk_event_publication_archive PRIMARY KEY (id)
);

-- 2. ShedLock distributed scheduler coordination (platform-scoped, no RLS)
CREATE TABLE shedlock (
    name VARCHAR(64) NOT NULL,
    lock_until TIMESTAMP(3) NOT NULL,
    locked_at TIMESTAMP(3) NOT NULL,
    locked_by VARCHAR(255) NOT NULL,
    PRIMARY KEY (name)
);

-- 3. Shared Row-Level Security helper for tenant-owned tables
CREATE OR REPLACE FUNCTION enforce_tenant_row_level_security(target_table REGCLASS)
RETURNS VOID
LANGUAGE plpgsql
AS $$
BEGIN
    EXECUTE format('ALTER TABLE %s ENABLE ROW LEVEL SECURITY', target_table);
    EXECUTE format('ALTER TABLE %s FORCE ROW LEVEL SECURITY', target_table);
    EXECUTE format('DROP POLICY IF EXISTS tenant_isolation ON %s', target_table);
    EXECUTE format(
        'CREATE POLICY tenant_isolation ON %s FOR ALL '
        || 'USING (tenant_id = NULLIF(current_setting(''app.current_tenant'', true), '''')) '
        || 'WITH CHECK (tenant_id = NULLIF(current_setting(''app.current_tenant'', true), ''''))',
        target_table);
END;
$$;

-- 4. Deployment targets & routing control plane (platform-scoped, no RLS)
CREATE TABLE deployment_targets (
    id VARCHAR(100) PRIMARY KEY,
    target_type VARCHAR(32) NOT NULL,
    protocol VARCHAR(16) NOT NULL,
    private_origin VARCHAR(512) NOT NULL,
    health_path VARCHAR(255) NOT NULL,
    target_status VARCHAR(32) NOT NULL,
    capacity_state VARCHAR(32) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT ck_deployment_targets_protocol CHECK (protocol IN ('http', 'https'))
);

CREATE INDEX idx_deployment_targets_routable
    ON deployment_targets (target_status, target_type);

INSERT INTO deployment_targets (
    id,
    target_type,
    protocol,
    private_origin,
    health_path,
    target_status,
    capacity_state,
    created_at,
    updated_at
)
VALUES (
    'shared-pool',
    'SHARED_POOL',
    'http',
    'http://backend:8080',
    '/actuator/health/readiness',
    'HEALTHY',
    'AVAILABLE',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP
)
ON CONFLICT (id) DO NOTHING;

-- 5. Tenants, domains, feature flags, plan limits, and settings
CREATE TABLE tenants (
    id VARCHAR(36) PRIMARY KEY,
    name VARCHAR(150) NOT NULL,
    deployment_mode VARCHAR(24) NOT NULL,
    database_config_id VARCHAR(200),
    plan_id VARCHAR(100) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_tenants_status ON tenants (status);

CREATE TABLE tenant_domains (
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    domain VARCHAR(253) NOT NULL,
    domain_status VARCHAR(32) NOT NULL DEFAULT 'REQUESTED',
    frontend_origin VARCHAR(512),
    target_id VARCHAR(100) REFERENCES deployment_targets (id),
    directory_version BIGINT NOT NULL DEFAULT 0,
    requested_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    verified_at TIMESTAMP WITH TIME ZONE,
    activated_at TIMESTAMP WITH TIME ZONE,
    suspended_at TIMESTAMP WITH TIME ZONE,
    suspension_reason VARCHAR(32),
    operation_state VARCHAR(32) NOT NULL DEFAULT 'IDLE',
    operation_updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    external_hostname_id VARCHAR(100),
    retry_count INTEGER NOT NULL DEFAULT 0,
    next_retry_at TIMESTAMP WITH TIME ZONE,
    last_failure_code VARCHAR(100),
    ownership_verification_name VARCHAR(255),
    ownership_verification_value VARCHAR(512),
    PRIMARY KEY (tenant_id, domain),
    CONSTRAINT uk_tenant_domains_domain UNIQUE (domain)
);

CREATE INDEX idx_tenant_domains_directory
    ON tenant_domains (domain_status, directory_version);

CREATE INDEX idx_tenant_domains_target
    ON tenant_domains (target_id)
    WHERE target_id IS NOT NULL;

CREATE INDEX idx_tenant_domains_provisioning_due
    ON tenant_domains (domain_status, next_retry_at);

CREATE TABLE tenant_directory_state (
    singleton_id SMALLINT PRIMARY KEY CHECK (singleton_id = 1),
    current_version BIGINT NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

INSERT INTO tenant_directory_state (singleton_id, current_version, updated_at)
VALUES (1, 0, CURRENT_TIMESTAMP);

CREATE TABLE tenant_domain_operations (
    id VARCHAR(36) PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    domain VARCHAR(253) NOT NULL,
    operation_type VARCHAR(32) NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    operation_state VARCHAR(32) NOT NULL,
    directory_version BIGINT,
    requested_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE,
    failure_code VARCHAR(100),
    CONSTRAINT uk_tenant_domain_operations_idempotency UNIQUE (tenant_id, domain, operation_type, idempotency_key),
    CONSTRAINT fk_tenant_domain_operations_domain
        FOREIGN KEY (tenant_id, domain)
        REFERENCES tenant_domains (tenant_id, domain) ON DELETE CASCADE
);

CREATE INDEX idx_tenant_domain_operations_pending
    ON tenant_domain_operations (operation_state, requested_at);

CREATE TABLE tenant_target_transitions (
    id VARCHAR(36) PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    domain VARCHAR(253) NOT NULL,
    from_target_id VARCHAR(100) REFERENCES deployment_targets (id),
    to_target_id VARCHAR(100) NOT NULL REFERENCES deployment_targets (id),
    transition_state VARCHAR(32) NOT NULL,
    data_validation_checksum VARCHAR(128),
    initiated_by VARCHAR(150) NOT NULL,
    failure_reason VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    completed_at TIMESTAMP WITH TIME ZONE
);

CREATE INDEX idx_tenant_target_transitions_tenant
    ON tenant_target_transitions (tenant_id, created_at DESC);

CREATE TABLE r2_cors_revisions (
    version BIGINT PRIMARY KEY,
    origins_json TEXT NOT NULL,
    applied_at TIMESTAMP WITH TIME ZONE NOT NULL,
    rollback_of_version BIGINT,
    status VARCHAR(32) NOT NULL
);

CREATE TABLE tenant_feature_flags (
    id VARCHAR(36) PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id) ON DELETE CASCADE,
    feature_name VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL,
    effective_from TIMESTAMP WITH TIME ZONE NOT NULL,
    effective_until TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_tenant_feature_flags_tenant_feature UNIQUE (tenant_id, feature_name)
);

CREATE INDEX idx_tenant_feature_flags_tenant_id ON tenant_feature_flags (tenant_id);

CREATE TABLE tenant_plan_limits (
    tenant_id VARCHAR(36) PRIMARY KEY REFERENCES tenants (id) ON DELETE CASCADE,
    plan_id VARCHAR(100) NOT NULL,
    max_products INTEGER NOT NULL CHECK (max_products >= 0),
    max_assets BIGINT NOT NULL CHECK (max_assets >= 0),
    max_storage_bytes BIGINT NOT NULL CHECK (max_storage_bytes >= 0),
    max_admin_users INTEGER NOT NULL CHECK (max_admin_users >= 0),
    max_domains INTEGER NOT NULL CHECK (max_domains >= 0),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE tenant_settings (
    tenant_id VARCHAR(36) PRIMARY KEY REFERENCES tenants (id),
    display_name VARCHAR(150),
    currency VARCHAR(3) NOT NULL DEFAULT 'COP',
    timezone VARCHAR(64) NOT NULL DEFAULT 'America/Bogota',
    contact_email VARCHAR(255),
    contact_phone VARCHAR(50),
    whatsapp_number VARCHAR(50),
    instagram_url VARCHAR(255),
    facebook_url VARCHAR(255),
    tiktok_url VARCHAR(255),
    address VARCHAR(500),
    primary_color VARCHAR(7),
    accent_color VARCHAR(7),
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT NOW()
);

SELECT enforce_tenant_row_level_security('tenant_settings');

-- 6. Identity management (Keycloak-backed users; tenant-scoped with RLS)
CREATE TABLE users (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(36) NOT NULL REFERENCES tenants (id),
    keycloak_id VARCHAR(255) NOT NULL,
    username VARCHAR(150) NOT NULL,
    email VARCHAR(320) NOT NULL,
    status VARCHAR(16) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    last_login_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uk_users_tenant_keycloak UNIQUE (tenant_id, keycloak_id),
    CONSTRAINT uk_users_tenant_username UNIQUE (tenant_id, username)
);

CREATE INDEX idx_users_tenant_id ON users (tenant_id);

SELECT enforce_tenant_row_level_security('users');
