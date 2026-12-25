package com.rafaga.backend.tenant.infrastructure.persistence;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TenantSuperAdminAccessRepository
        extends JpaRepository<TenantSuperAdminAccessEntity, TenantSuperAdminAccessId> {

    List<TenantSuperAdminAccessEntity> findByIdTenantIdOrderByGrantedAtAsc(String tenantId);

    boolean existsByIdTenantIdAndIdSuperAdminKeycloakId(String tenantId, String superAdminKeycloakId);

    long deleteByIdTenantIdAndIdSuperAdminKeycloakId(String tenantId, String superAdminKeycloakId);
}
