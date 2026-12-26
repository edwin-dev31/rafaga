package com.rafaga.backend.tenant.application;

import java.util.Optional;

public interface TenantLimitsQuery {
    TenantLimits getLimits(String tenantId);

    Optional<TenantLimits> findLimits(String tenantId);

    /**
     * Acquires a row-level pessimistic write lock on the tenant's plan limits within an active
     * transaction to serialize concurrent resource creations (e.g. bulk catalog imports).
     */
    default Optional<TenantLimits> lockAndFindLimits(String tenantId) {
        return findLimits(tenantId);
    }
}
