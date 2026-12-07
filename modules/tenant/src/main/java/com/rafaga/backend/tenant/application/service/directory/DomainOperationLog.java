package com.rafaga.backend.tenant.application.service.directory;

import com.rafaga.backend.tenant.domain.model.DomainOperationState;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryStateRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainOperation;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainOperationRepository;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public final class DomainOperationLog {
    private final TenantDirectoryStateRepository state;
    private final TenantDomainOperationRepository operations;

    public DomainOperationLog(
            TenantDirectoryStateRepository state,
            TenantDomainOperationRepository operations) {
        this.state = state;
        this.operations = operations;
    }

    public long advanceVersion(Instant now) {
        return state.findBySingletonId((short) 1)
                .orElseThrow(() -> new IllegalStateException("Tenant directory state row is missing"))
                .advance(now);
    }

    public Optional<TenantDomainOperation> findCompleted(
            String tenantId, String domain, String operationType, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return Optional.empty();
        }
        return operations.findByTenantIdAndDomainAndTypeAndKey(tenantId, domain, operationType, idempotencyKey.trim())
                .filter(op -> op.getState() == DomainOperationState.SUCCEEDED);
    }

    public void recordCompleted(
            String tenantId, String domain, String operationType, String idempotencyKey, long version, Instant now) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            return;
        }
        String key = idempotencyKey.trim();
        if (operations.findByTenantIdAndDomainAndTypeAndKey(tenantId, domain, operationType, key).isPresent()) {
            return;
        }
        TenantDomainOperation operation = new TenantDomainOperation(
                UUID.randomUUID().toString(), tenantId, domain, operationType, key, now);
        operation.complete(version, now);
        operations.save(operation);
    }
}
