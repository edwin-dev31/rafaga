package com.rafaga.backend.tenant.infrastructure.persistence;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TenantPlanLimitsRepository extends JpaRepository<TenantPlanLimitsEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT l FROM TenantPlanLimitsEntity l WHERE l.tenantId = :tenantId")
    Optional<TenantPlanLimitsEntity> findByTenantIdForUpdate(@Param("tenantId") String tenantId);
}
