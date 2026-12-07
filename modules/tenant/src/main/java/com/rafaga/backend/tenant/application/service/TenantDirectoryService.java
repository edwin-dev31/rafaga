package com.rafaga.backend.tenant.application.service;

import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimits;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import com.rafaga.backend.tenant.application.exception.TenantNotFoundException;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.application.service.directory.DomainAddressValidator;
import com.rafaga.backend.tenant.application.service.directory.DomainOperationLog;
import com.rafaga.backend.tenant.application.service.directory.TenantDirectorySnapshotBuilder;
import com.rafaga.backend.tenant.domain.event.TenantDirectoryChangedEvent;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetView;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.domain.model.TenantDirectorySnapshot;
import com.rafaga.backend.tenant.domain.model.TenantDomainView;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryStateRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControl;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControlRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainOperation;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainOperationRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Control-plane service and versioned read model for the gateway. */
@Service
public class TenantDirectoryService {
    public static final String DEFAULT_SHARED_POOL_TARGET_ID = "shared-pool";

    private final TenantDomainControlRepository domains;
    private final DeploymentTargetRepository targets;
    private final TenantRegistry tenantRegistry;
    private final ApplicationEventPublisher events;
    private final TenantLimitsQuery limitsQuery;
    private final TenantDirectorySnapshotBuilder snapshotBuilder;
    private final DomainOperationLog operationLog;
    private final Clock clock;

    public TenantDirectoryService(
            TenantDomainControlRepository domains,
            TenantDirectoryStateRepository state,
            DeploymentTargetRepository targets,
            TenantDomainOperationRepository operations,
            TenantRegistry tenantRegistry,
            ApplicationEventPublisher events) {
        this(domains, state, targets, operations, tenantRegistry, events, (TenantLimitsQuery) null);
    }

    @Autowired
    public TenantDirectoryService(
            TenantDomainControlRepository domains,
            TenantDirectoryStateRepository state,
            DeploymentTargetRepository targets,
            TenantDomainOperationRepository operations,
            TenantRegistry tenantRegistry,
            ApplicationEventPublisher events,
            ObjectProvider<TenantLimitsQuery> limitsQueryProvider) {
        this(domains, state, targets, operations, tenantRegistry, events, limitsQueryProvider.getIfAvailable());
    }

    TenantDirectoryService(
            TenantDomainControlRepository domains,
            TenantDirectoryStateRepository state,
            DeploymentTargetRepository targets,
            TenantDomainOperationRepository operations,
            TenantRegistry tenantRegistry,
            ApplicationEventPublisher events,
            TenantLimitsQuery limitsQuery) {
        this.domains = domains;
        this.targets = targets;
        this.tenantRegistry = tenantRegistry;
        this.events = events;
        this.limitsQuery = limitsQuery;
        this.snapshotBuilder = new TenantDirectorySnapshotBuilder(domains, state, targets);
        this.operationLog = new DomainOperationLog(state, operations);
        this.clock = Clock.systemUTC();
    }

    @Transactional(readOnly = true)
    public TenantDirectorySnapshot snapshot(long afterVersion) {
        return snapshotBuilder.build(afterVersion);
    }

    @Transactional
    public TenantDomainView requestDomain(
            String tenantId,
            String rawDomain,
            String frontendOrigin,
            String requestedTargetId,
            String idempotencyKey) {
        tenantRegistry.findById(tenantId)
                .orElseThrow(() -> new TenantNotFoundException(tenantId));
        String domain = DomainAddressValidator.normalizeDomain(rawDomain);
        String resolvedTargetId = resolveTargetId(requestedTargetId);
        if (frontendOrigin != null && !frontendOrigin.isBlank()) {
            validateHttpsOrigin(frontendOrigin);
        }
        if (operationLog.findCompleted(tenantId, domain, "REQUEST", idempotencyKey).isPresent()) {
            return domain(tenantId, domain);
        }
        Optional<TenantDomainControl> existingDomain = domains.findByDomain(domain);
        if (existingDomain.isPresent()) {
            if (existingDomain.get().getTenantId().equals(tenantId)) {
                throw new IllegalStateException("Domain already registered for tenant: " + domain);
            }
            throw new IllegalStateException("Domain is already owned by another tenant");
        }
        if (limitsQuery != null) {
            TenantLimits limits = limitsQuery.getLimits(tenantId);
            long currentDomains = domains.countByTenantId(tenantId);
            if (currentDomains >= limits.maxDomains()) {
                throw new TenantLimitExceededException("domains", limits.maxDomains(), currentDomains);
            }
        }
        Instant now = Instant.now(clock);
        long version = operationLog.advanceVersion(now);
        TenantDomainControl created = new TenantDomainControl(
                tenantId,
                domain,
                DomainStatus.REQUESTED,
                frontendOrigin == null || frontendOrigin.isBlank() ? null : frontendOrigin.trim(),
                resolvedTargetId,
                now);
        created.configure(created.getFrontendOrigin(), created.getTargetId(), version, now);
        domains.save(created);
        operationLog.recordCompleted(tenantId, domain, "REQUEST", idempotencyKey, version, now);
        events.publishEvent(new TenantDirectoryChangedEvent(version, domain));
        return DomainAddressValidator.toView(created, targetTypeFor(created.getTargetId()));
    }

    @Transactional
    public long configure(
            String tenantId,
            String rawDomain,
            String frontendOrigin,
            String requestedTargetId,
            String idempotencyKey) {
        String domain = DomainAddressValidator.normalizeDomain(rawDomain);
        validateHttpsOrigin(frontendOrigin);
        TenantDomainControl controlledDomain = domains.findByTenantIdAndDomain(tenantId, domain)
                .orElseThrow(() -> new IllegalArgumentException("Unknown tenant domain"));
        String resolvedTargetId = resolveTargetId(
                requestedTargetId != null ? requestedTargetId : controlledDomain.getTargetId());

        Optional<TenantDomainOperation> existingOp =
                operationLog.findCompleted(tenantId, domain, "CONFIGURE", idempotencyKey);
        if (existingOp.isPresent() && existingOp.get().getDirectoryVersion() != null) {
            return existingOp.get().getDirectoryVersion();
        }
        if (Objects.equals(controlledDomain.getFrontendOrigin(), frontendOrigin.trim())
                && Objects.equals(controlledDomain.getTargetId(), resolvedTargetId)) {
            Instant now = Instant.now(clock);
            operationLog.recordCompleted(
                    tenantId, domain, "CONFIGURE", idempotencyKey, controlledDomain.getDirectoryVersion(), now);
            return controlledDomain.getDirectoryVersion();
        }
        Instant now = Instant.now(clock);
        long version = operationLog.advanceVersion(now);
        controlledDomain.configure(frontendOrigin.trim(), resolvedTargetId, version, now);
        operationLog.recordCompleted(tenantId, domain, "CONFIGURE", idempotencyKey, version, now);
        events.publishEvent(new TenantDirectoryChangedEvent(version, domain));
        return version;
    }

    @Transactional
    public long transition(String tenantId, String rawDomain, DomainStatus target, String idempotencyKey) {
        String domain = DomainAddressValidator.normalizeDomain(rawDomain);
        String operationType = "TRANSITION_" + target.name();
        TenantDomainControl controlledDomain = domains.findByTenantIdAndDomain(tenantId, domain)
                .orElseThrow(() -> new IllegalArgumentException("Unknown tenant domain"));

        Optional<TenantDomainOperation> existingOp =
                operationLog.findCompleted(tenantId, domain, operationType, idempotencyKey);
        if (existingOp.isPresent() && existingOp.get().getDirectoryVersion() != null) {
            return existingOp.get().getDirectoryVersion();
        }
        if (controlledDomain.getStatus() == target) {
            Instant now = Instant.now(clock);
            operationLog.recordCompleted(
                    tenantId, domain, operationType, idempotencyKey, controlledDomain.getDirectoryVersion(), now);
            return controlledDomain.getDirectoryVersion();
        }
        if (target == DomainStatus.ACTIVE) {
            validateReadyForActivation(controlledDomain);
        }
        Instant now = Instant.now(clock);
        long version = operationLog.advanceVersion(now);
        controlledDomain.transition(target, version, now);
        operationLog.recordCompleted(tenantId, domain, operationType, idempotencyKey, version, now);
        events.publishEvent(new TenantDirectoryChangedEvent(version, domain));
        return version;
    }

    @Transactional
    public void suspendAllDomainsIfTenantInactive(String tenantId) {
        boolean stillInactive = tenantRegistry.findById(tenantId)
                .map(tenant -> tenant.status() == TenantStatus.INACTIVE)
                .orElse(false);
        if (!stillInactive) {
            return;
        }
        suspendAllDomainsForTenant(tenantId);
    }

    @Transactional
    public void suspendAllDomainsForTenant(String tenantId) {
        List<TenantDomainControl> tenantDomains = domains.findByTenantIdOrderByDomain(tenantId);
        Instant now = Instant.now(clock);
        for (TenantDomainControl domain : tenantDomains) {
            if (domain.getStatus() == DomainStatus.ACTIVE) {
                long version = operationLog.advanceVersion(now);
                domain.suspendForTenantDeactivation(version, now);
                events.publishEvent(new TenantDirectoryChangedEvent(version, domain.getDomain()));
            }
        }
    }

    @Transactional
    public void reactivateSuspendedDomainsForTenant(String tenantId) {
        List<TenantDomainControl> tenantDomains = domains.findByTenantIdOrderByDomain(tenantId);
        Instant now = Instant.now(clock);
        for (TenantDomainControl domain : tenantDomains) {
            if (domain.getStatus() == DomainStatus.SUSPENDED
                    && TenantDomainControl.SUSPENSION_REASON_TENANT_DEACTIVATED.equals(domain.getSuspensionReason())
                    && domain.getFrontendOrigin() != null
                    && !domain.getFrontendOrigin().isBlank()) {
                long version = operationLog.advanceVersion(now);
                domain.transition(DomainStatus.ACTIVE, version, now);
                events.publishEvent(new TenantDirectoryChangedEvent(version, domain.getDomain()));
            }
        }
    }

    @Transactional(readOnly = true)
    public List<TenantDomainView> domains(String tenantId) {
        Map<String, DeploymentTargetType> targetTypes = targets.findAll().stream()
                .collect(Collectors.toMap(DeploymentTargetEntity::getId, DeploymentTargetEntity::getTargetType));
        return domains.findByTenantIdOrderByDomain(tenantId).stream()
                .map(domain -> DomainAddressValidator.toView(
                        domain, targetTypes.getOrDefault(domain.getTargetId(), DeploymentTargetType.SHARED_POOL)))
                .toList();
    }

    @Transactional(readOnly = true)
    public TenantDomainView domain(String tenantId, String rawDomain) {
        String domain = DomainAddressValidator.normalizeDomain(rawDomain);
        TenantDomainControl controlledDomain = domains.findByTenantIdAndDomain(tenantId, domain)
                .orElseThrow(() -> new IllegalArgumentException("Unknown tenant domain"));
        return DomainAddressValidator.toView(controlledDomain, targetTypeFor(controlledDomain.getTargetId()));
    }

    @Transactional(readOnly = true)
    public List<DeploymentTargetView> targets() {
        return targets.findAll().stream()
                .map(target -> new DeploymentTargetView(
                        target.getId(),
                        target.getTargetType(),
                        target.getProtocol(),
                        target.getPrivateOrigin(),
                        target.getHealthPath(),
                        target.getStatus(),
                        target.getCapacity(),
                        target.getUpdatedAt()))
                .toList();
    }

    public static void validateHttpsOrigin(String origin) {
        DomainAddressValidator.validateHttpsOrigin(origin);
    }

    private void validateReadyForActivation(TenantDomainControl domain) {
        if (domain.getFrontendOrigin() == null || domain.getFrontendOrigin().isBlank()) {
            throw new IllegalStateException("Cannot activate domain without a verified frontendOrigin");
        }
        String targetId = domain.getTargetId();
        if (targetId != null) {
            DeploymentTargetEntity target = targets.findById(targetId)
                    .orElseThrow(() -> new IllegalStateException("Deployment target not found: " + targetId));
            if (!target.getStatus().isRoutable()) {
                throw new IllegalStateException("Deployment target is not healthy/routable: " + targetId);
            }
        }
    }

    private String resolveTargetId(String requestedTargetId) {
        String targetId = (requestedTargetId == null || requestedTargetId.isBlank())
                ? DEFAULT_SHARED_POOL_TARGET_ID
                : requestedTargetId.trim();
        if (!targets.existsById(targetId)) {
            throw new IllegalArgumentException("Unknown deployment target: " + targetId);
        }
        return targetId;
    }

    private DeploymentTargetType targetTypeFor(String targetId) {
        if (targetId == null) {
            return DeploymentTargetType.SHARED_POOL;
        }
        return targets.findById(targetId)
                .map(DeploymentTargetEntity::getTargetType)
                .orElse(DeploymentTargetType.SHARED_POOL);
    }
}
