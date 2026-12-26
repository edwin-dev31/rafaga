package com.rafaga.backend.tenant.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;

@Entity
@Table(name = "tenant_super_admin_access")
public class TenantSuperAdminAccessEntity {
    @EmbeddedId
    private TenantSuperAdminAccessId id;

    @Column(name = "granted_by_keycloak_id", length = 255, nullable = false)
    private String grantedByKeycloakId;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    protected TenantSuperAdminAccessEntity() {
    }

    public TenantSuperAdminAccessEntity(
            String tenantId,
            String superAdminKeycloakId,
            String grantedByKeycloakId,
            Instant grantedAt) {
        this.id = new TenantSuperAdminAccessId(tenantId, superAdminKeycloakId);
        this.grantedByKeycloakId = Objects.requireNonNull(grantedByKeycloakId, "grantedByKeycloakId must not be null");
        this.grantedAt = Objects.requireNonNull(grantedAt, "grantedAt must not be null");
    }

    public TenantSuperAdminAccessId getId() {
        return id;
    }

    public String getTenantId() {
        return id.getTenantId();
    }

    public String getSuperAdminKeycloakId() {
        return id.getSuperAdminKeycloakId();
    }

    public String getGrantedByKeycloakId() {
        return grantedByKeycloakId;
    }

    public Instant getGrantedAt() {
        return grantedAt;
    }
}
