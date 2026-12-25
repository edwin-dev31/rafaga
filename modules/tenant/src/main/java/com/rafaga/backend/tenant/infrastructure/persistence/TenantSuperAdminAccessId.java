package com.rafaga.backend.tenant.infrastructure.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class TenantSuperAdminAccessId implements Serializable {
    @Column(name = "tenant_id", length = 36, nullable = false)
    private String tenantId;

    @Column(name = "super_admin_keycloak_id", length = 255, nullable = false)
    private String superAdminKeycloakId;

    protected TenantSuperAdminAccessId() {
    }

    public TenantSuperAdminAccessId(String tenantId, String superAdminKeycloakId) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.superAdminKeycloakId = Objects.requireNonNull(superAdminKeycloakId, "superAdminKeycloakId must not be null");
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getSuperAdminKeycloakId() {
        return superAdminKeycloakId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof TenantSuperAdminAccessId that)) {
            return false;
        }
        return Objects.equals(tenantId, that.tenantId)
                && Objects.equals(superAdminKeycloakId, that.superAdminKeycloakId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tenantId, superAdminKeycloakId);
    }
}
