package com.rafaga.backend.tenant.application.service;

import com.rafaga.backend.tenant.application.exception.TenantNotFoundException;
import com.rafaga.backend.tenant.application.port.SuperAdminIdentityVerifier;
import com.rafaga.backend.tenant.domain.model.Tenant;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantJpaRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Manages per-tenant SUPER_ADMIN ownership and explicit delegated maintenance access.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Only the owning SUPER_ADMIN (the account that registered the tenant) can grant or revoke
 *       delegated access for other SUPER_ADMIN accounts.</li>
 *   <li>Delegated SUPER_ADMINs can operate/maintain the tenant but cannot add third-party delegates
 *       or revoke the owner.</li>
 *   <li>Unowned tenants (owner == null) fail-closed on tenant-scoped operational endpoints.</li>
 * </ul>
 */
@Service
public class TenantSuperAdminAccessService {
    private static final Logger log = LoggerFactory.getLogger(TenantSuperAdminAccessService.class);

    private final TenantJpaRepository tenantRepository;
    private final TenantSuperAdminAccessRepository accessRepository;
    private final ObjectProvider<SuperAdminIdentityVerifier> identityVerifierProvider;
    private final Clock clock;

    @Autowired
    public TenantSuperAdminAccessService(
            TenantJpaRepository tenantRepository,
            TenantSuperAdminAccessRepository accessRepository,
            ObjectProvider<SuperAdminIdentityVerifier> identityVerifierProvider) {
        this(tenantRepository, accessRepository, identityVerifierProvider, Clock.systemUTC());
    }

    TenantSuperAdminAccessService(
            TenantJpaRepository tenantRepository,
            TenantSuperAdminAccessRepository accessRepository,
            ObjectProvider<SuperAdminIdentityVerifier> identityVerifierProvider,
            Clock clock) {
        this.tenantRepository = tenantRepository;
        this.accessRepository = accessRepository;
        this.identityVerifierProvider = identityVerifierProvider;
        this.clock = clock;
    }

    @Transactional
    public void assignOwner(String tenantId, String ownerKeycloakId) {
        if (ownerKeycloakId == null || ownerKeycloakId.isBlank()) {
            return;
        }
        Tenant tenant = tenantRepository.findById(tenantId)
                .orElseThrow(() -> new TenantNotFoundException(tenantId));
        if (tenant.getOwnerSuperAdminKeycloakId() == null) {
            tenant.setOwnerSuperAdminKeycloakId(ownerKeycloakId.trim());
            tenantRepository.save(tenant);
            log.info("Assigned SUPER_ADMIN owner tenantId={} ownerKeycloakId={}",
                    sanitizeForLog(tenant.getId()), sanitizeForLog(ownerKeycloakId));
        }
    }

    /**
     * Strict fail-closed check for tenant-scoped operational endpoints (/api/products, /api/media,
     * /api/catalog/import, /api/tenant/**, etc.).
     */
    @Transactional(readOnly = true)
    public boolean hasTenantOperationAccess(String tenantId, String superAdminKeycloakId) {
        if (superAdminKeycloakId == null || superAdminKeycloakId.isBlank()) {
            return false;
        }
        String actor = superAdminKeycloakId.trim();
        Tenant tenant = tenantRepository.findById(tenantId).orElse(null);
        if (tenant == null || tenant.getOwnerSuperAdminKeycloakId() == null) {
            return false;
        }
        if (tenant.getOwnerSuperAdminKeycloakId().equals(actor)) {
            return true;
        }
        return accessRepository.existsByIdTenantIdAndIdSuperAdminKeycloakId(tenantId, actor);
    }

    /**
     * Check for platform admin endpoints scoped to a specific tenant (/api/admin/tenants/{tenantId}/**).
     * Enforces strict owner-or-delegate isolation for owned tenants; legacy unowned tenants remain
     * manageable until claimed so pre-existing environments are not locked out.
     */
    @Transactional(readOnly = true)
    public boolean hasAdminManagementAccess(String tenantId, String superAdminKeycloakId) {
        if (superAdminKeycloakId == null || superAdminKeycloakId.isBlank()) {
            return false;
        }
        String actor = superAdminKeycloakId.trim();
        Tenant tenant = tenantRepository.findById(tenantId).orElse(null);
        if (tenant == null) {
            return true; // Let controller return 404 TenantNotFoundException
        }
        String owner = tenant.getOwnerSuperAdminKeycloakId();
        if (owner == null) {
            return true;
        }
        return owner.equals(actor)
                || accessRepository.existsByIdTenantIdAndIdSuperAdminKeycloakId(tenantId, actor);
    }

    @Transactional(readOnly = true)
    public AccessSnapshot getAccess(String tenantId, String actorKeycloakId) {
        Tenant tenant = requireTenant(tenantId);
        requireOwnerOrUnowned(tenant, actorKeycloakId);
        List<DelegatedAccess> delegates = accessRepository.findByIdTenantIdOrderByGrantedAtAsc(tenantId).stream()
                .map(e -> new DelegatedAccess(e.getSuperAdminKeycloakId(), e.getGrantedByKeycloakId(), e.getGrantedAt()))
                .toList();
        return new AccessSnapshot(tenantId, tenant.getOwnerSuperAdminKeycloakId(), delegates);
    }

    @Transactional
    public AccessSnapshot grantAccess(String tenantId, String targetKeycloakId, String actorKeycloakId) {
        if (targetKeycloakId == null || targetKeycloakId.isBlank()) {
            throw new IllegalArgumentException("superAdminKeycloakId must not be blank");
        }
        String target = targetKeycloakId.trim();
        String actor = requireActor(actorKeycloakId);
        Tenant tenant = requireTenant(tenantId);
        requireOwner(tenant, actor);

        if (target.equals(tenant.getOwnerSuperAdminKeycloakId())) {
            throw new IllegalArgumentException("Tenant owner already has full access");
        }
        SuperAdminIdentityVerifier verifier = identityVerifierProvider.getIfAvailable();
        if (verifier != null && !verifier.isSuperAdminAccount(target)) {
            throw new IllegalArgumentException("Target account is not an active SUPER_ADMIN: " + target);
        }

        if (!accessRepository.existsByIdTenantIdAndIdSuperAdminKeycloakId(tenant.getId(), target)) {
            accessRepository.save(new TenantSuperAdminAccessEntity(tenant.getId(), target, actor, clock.instant()));
            log.info("Granted delegated SUPER_ADMIN access tenantId={} target={} grantedBy={}",
                    sanitizeForLog(tenant.getId()), sanitizeForLog(target), sanitizeForLog(actor));
        }
        return getAccess(tenant.getId(), actor);
    }

    @Transactional
    public AccessSnapshot revokeAccess(String tenantId, String targetKeycloakId, String actorKeycloakId) {
        if (targetKeycloakId == null || targetKeycloakId.isBlank()) {
            throw new IllegalArgumentException("superAdminKeycloakId must not be blank");
        }
        String target = targetKeycloakId.trim();
        String actor = requireActor(actorKeycloakId);
        Tenant tenant = requireTenant(tenantId);
        requireOwner(tenant, actor);

        if (target.equals(tenant.getOwnerSuperAdminKeycloakId())) {
            throw new IllegalArgumentException("Cannot revoke access from the tenant owner");
        }
        accessRepository.deleteByIdTenantIdAndIdSuperAdminKeycloakId(tenant.getId(), target);
        log.info("Revoked delegated SUPER_ADMIN access tenantId={} target={} revokedBy={}",
                sanitizeForLog(tenant.getId()), sanitizeForLog(target), sanitizeForLog(actor));
        return getAccess(tenant.getId(), actor);
    }

    private static String sanitizeForLog(String value) {
        return value == null ? "null" : value.trim().replaceAll("[\\r\\n\\t]", "_");
    }

    private Tenant requireTenant(String tenantId) {
        return tenantRepository.findById(tenantId)
                .orElseThrow(() -> new TenantNotFoundException(tenantId));
    }

    private static String requireActor(String actorKeycloakId) {
        if (actorKeycloakId == null || actorKeycloakId.isBlank()) {
            throw new AccessDeniedException("Authenticated SUPER_ADMIN subject is required");
        }
        return actorKeycloakId.trim();
    }

    private static void requireOwner(Tenant tenant, String actor) {
        String owner = tenant.getOwnerSuperAdminKeycloakId();
        if (owner == null || !owner.equals(actor)) {
            throw new AccessDeniedException("Only the tenant owning SUPER_ADMIN can manage delegated access");
        }
    }

    private static void requireOwnerOrUnowned(Tenant tenant, String actorKeycloakId) {
        String owner = tenant.getOwnerSuperAdminKeycloakId();
        if (owner != null && !owner.equals(actorKeycloakId)) {
            throw new AccessDeniedException("Only the tenant owning SUPER_ADMIN can inspect delegated access");
        }
    }

    public record AccessSnapshot(
            String tenantId,
            String ownerSuperAdminKeycloakId,
            List<DelegatedAccess> delegatedSuperAdmins) {
    }

    public record DelegatedAccess(
            String superAdminKeycloakId,
            String grantedByKeycloakId,
            Instant grantedAt) {
    }
}
