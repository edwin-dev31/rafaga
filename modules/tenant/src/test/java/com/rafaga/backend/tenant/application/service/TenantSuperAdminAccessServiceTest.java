package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.exception.TenantNotFoundException;
import com.rafaga.backend.tenant.application.port.SuperAdminIdentityVerifier;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.Tenant;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantJpaRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.access.AccessDeniedException;

class TenantSuperAdminAccessServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-25T16:00:00Z");

    private TenantJpaRepository tenantRepo;
    private TenantSuperAdminAccessRepository accessRepo;
    private SuperAdminIdentityVerifier verifier;
    private TenantSuperAdminAccessService service;

    @SuppressWarnings("unchecked")
    @BeforeEach
    void setUp() {
        tenantRepo = mock(TenantJpaRepository.class);
        accessRepo = mock(TenantSuperAdminAccessRepository.class);
        verifier = mock(SuperAdminIdentityVerifier.class);
        ObjectProvider<SuperAdminIdentityVerifier> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(verifier);
        service = new TenantSuperAdminAccessService(tenantRepo, accessRepo, provider, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void assignsOwnerOnceAndEnforcesOperationAndAdminAccess() {
        Tenant tenant = new Tenant("t-1", "Ecomoda", DeploymentMode.SHARED_DB, null, "enterprise", TenantStatus.ACTIVE, NOW);
        when(tenantRepo.findById("t-1")).thenReturn(Optional.of(tenant));

        // Unowned tenant fails closed on store operations, remains manageable on admin endpoints
        assertThat(service.hasTenantOperationAccess("t-1", "sa-owner")).isFalse();
        assertThat(service.hasAdminManagementAccess("t-1", "sa-owner")).isTrue();

        service.assignOwner("t-1", "sa-owner");
        assertThat(tenant.getOwnerSuperAdminKeycloakId()).isEqualTo("sa-owner");

        // Owner has full access; another SUPER_ADMIN is denied
        assertThat(service.hasTenantOperationAccess("t-1", "sa-owner")).isTrue();
        assertThat(service.hasAdminManagementAccess("t-1", "sa-owner")).isTrue();
        assertThat(service.hasTenantOperationAccess("t-1", "sa-other")).isFalse();
        assertThat(service.hasAdminManagementAccess("t-1", "sa-other")).isFalse();

        // Delegated SUPER_ADMIN gains access
        when(accessRepo.existsByIdTenantIdAndIdSuperAdminKeycloakId("t-1", "sa-delegate")).thenReturn(true);
        assertThat(service.hasTenantOperationAccess("t-1", "sa-delegate")).isTrue();
        assertThat(service.hasAdminManagementAccess("t-1", "sa-delegate")).isTrue();
    }

    @Test
    void onlyOwnerCanGrantOrRevokeDelegatedAccessAndValidatesTargetRole() {
        Tenant tenant = new Tenant("t-1", "Ecomoda", DeploymentMode.SHARED_DB, null, "enterprise", TenantStatus.ACTIVE, NOW);
        tenant.setOwnerSuperAdminKeycloakId("sa-owner");
        when(tenantRepo.findById("t-1")).thenReturn(Optional.of(tenant));
        when(verifier.isSuperAdminAccount("sa-delegate")).thenReturn(true);
        when(verifier.isSuperAdminAccount("not-super")).thenReturn(false);
        when(accessRepo.findByIdTenantIdOrderByGrantedAtAsc("t-1")).thenReturn(
                List.of(new TenantSuperAdminAccessEntity("t-1", "sa-delegate", "sa-owner", NOW)));

        // Non-owner cannot grant or revoke
        assertThatThrownBy(() -> service.grantAccess("t-1", "sa-third", "sa-delegate"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.revokeAccess("t-1", "sa-owner", "sa-delegate"))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.getAccess("t-1", "sa-delegate"))
                .isInstanceOf(AccessDeniedException.class);

        // Non-SUPER_ADMIN target is rejected
        assertThatThrownBy(() -> service.grantAccess("t-1", "not-super", "sa-owner"))
                .isInstanceOf(IllegalArgumentException.class);

        // Self-grant and revoking owner are rejected
        assertThatThrownBy(() -> service.grantAccess("t-1", "sa-owner", "sa-owner"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.revokeAccess("t-1", "sa-owner", "sa-owner"))
                .isInstanceOf(IllegalArgumentException.class);

        // Owner grants and revokes cleanly
        var snapshot = service.grantAccess("t-1", "sa-delegate", "sa-owner");
        verify(accessRepo).save(any(TenantSuperAdminAccessEntity.class));
        assertThat(snapshot.ownerSuperAdminKeycloakId()).isEqualTo("sa-owner");
        assertThat(snapshot.delegatedSuperAdmins()).hasSize(1);

        service.revokeAccess("t-1", "sa-delegate", "sa-owner");
        verify(accessRepo).deleteByIdTenantIdAndIdSuperAdminKeycloakId("t-1", "sa-delegate");
    }

    @Test
    void throwsNotFoundForMissingTenantAndCoversIdEquality() {
        when(tenantRepo.findById("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.getAccess("missing", "sa-owner"))
                .isInstanceOf(TenantNotFoundException.class);

        var id1 = new com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessId("t-1", "sa-1");
        var id2 = new com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessId("t-1", "sa-1");
        var id3 = new com.rafaga.backend.tenant.infrastructure.persistence.TenantSuperAdminAccessId("t-2", "sa-1");
        assertThat(id1).isEqualTo(id1).isEqualTo(id2).hasSameHashCodeAs(id2).isNotEqualTo(id3).isNotEqualTo("other");

        var entity = new TenantSuperAdminAccessEntity("t-1", "sa-1", "sa-owner", NOW);
        assertThat(entity.getId()).isEqualTo(id1);
        assertThat(entity.getTenantId()).isEqualTo("t-1");
        assertThat(entity.getSuperAdminKeycloakId()).isEqualTo("sa-1");
        assertThat(entity.getGrantedByKeycloakId()).isEqualTo("sa-owner");
        assertThat(entity.getGrantedAt()).isEqualTo(NOW);
    }
}
