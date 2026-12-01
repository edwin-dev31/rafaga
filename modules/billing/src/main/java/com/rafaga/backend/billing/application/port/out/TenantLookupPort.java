package com.rafaga.backend.billing.application.port.out;

import java.util.Optional;

/**
 * Single decoupling boundary for tenant lookups.
 * Delegates to {@code TenantRegistry} in the monolith and can be replaced
 * with an HTTP/gRPC adapter when extracting {@code modules:billing} to a microservice.
 */
public interface TenantLookupPort {

    Optional<TenantSummary> findById(String tenantId);
}
