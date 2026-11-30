package com.rafaga.backend.billing.infrastructure.tenant;

import com.rafaga.backend.billing.application.port.out.TenantLookupPort;
import com.rafaga.backend.billing.application.port.out.TenantSummary;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Monolith adapter implementing {@link TenantLookupPort} via {@link TenantRegistry}.
 * Single class to swap for an HTTP/gRPC client when extracting {@code modules:billing} to a microservice.
 */
@Component
@RequiredArgsConstructor
public class MonolithTenantLookupAdapter implements TenantLookupPort {

    private final TenantRegistry tenantRegistry;

    @Override
    public Optional<TenantSummary> findById(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return Optional.empty();
        }
        return tenantRegistry.findById(tenantId.trim())
                .map(config -> new TenantSummary(
                        config.tenantId(),
                        config.name(),
                        config.planId(),
                        config.status() == TenantStatus.ACTIVE));
    }
}
