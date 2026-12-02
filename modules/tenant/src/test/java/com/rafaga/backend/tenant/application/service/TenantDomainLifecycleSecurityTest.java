package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryState;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryStateRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControl;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControlRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainOperationRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class TenantDomainLifecycleSecurityTest {
    private static final String TENANT_ID = "tenant-sec-1";
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private TenantRegistry tenantRegistry;
    private TenantDomainControlRepository domainRepository;
    private TenantDirectoryStateRepository stateRepository;
    private ApplicationEventPublisher events;
    private TenantDirectoryService service;

    @BeforeEach
    void setUp() {
        tenantRegistry = mock(TenantRegistry.class);
        domainRepository = mock(TenantDomainControlRepository.class);
        DeploymentTargetRepository targetRepository = mock(DeploymentTargetRepository.class);
        stateRepository = mock(TenantDirectoryStateRepository.class);
        TenantDomainOperationRepository operationRepository = mock(TenantDomainOperationRepository.class);
        events = mock(ApplicationEventPublisher.class);
        TenantDirectoryState state = mock(TenantDirectoryState.class);
        when(state.advance(any(Instant.class))).thenReturn(10L, 11L, 12L);
        when(stateRepository.findBySingletonId((short) 1)).thenReturn(Optional.of(state));
        service = new TenantDirectoryService(
                domainRepository, stateRepository, targetRepository,
                operationRepository, tenantRegistry, events);
    }

    @Test
    void reactivateOnlyRestoresDomainsSuspendedByTenantDeactivationNotManualSuspension() {
        TenantDomainControl tenantSuspended = new TenantDomainControl(
                TENANT_ID, "shop.example.com", DomainStatus.ACTIVE,
                "https://shop.pages.dev", TenantDirectoryService.DEFAULT_SHARED_POOL_TARGET_ID, NOW);
        TenantDomainControl manuallySuspended = new TenantDomainControl(
                TENANT_ID, "abused.example.com", DomainStatus.ACTIVE,
                "https://abused.pages.dev", TenantDirectoryService.DEFAULT_SHARED_POOL_TARGET_ID, NOW);

        // Manual suspension happened before tenant deactivation
        manuallySuspended.transition(DomainStatus.SUSPENDED, 2L, NOW);
        assertThat(manuallySuspended.getSuspensionReason())
                .isEqualTo(TenantDomainControl.SUSPENSION_REASON_MANUAL);

        when(domainRepository.findByTenantIdOrderByDomain(TENANT_ID))
                .thenReturn(List.of(tenantSuspended, manuallySuspended));

        service.suspendAllDomainsForTenant(TENANT_ID);

        assertThat(tenantSuspended.getStatus()).isEqualTo(DomainStatus.SUSPENDED);
        assertThat(tenantSuspended.getSuspensionReason())
                .isEqualTo(TenantDomainControl.SUSPENSION_REASON_TENANT_DEACTIVATED);
        assertThat(manuallySuspended.getStatus()).isEqualTo(DomainStatus.SUSPENDED);
        assertThat(manuallySuspended.getSuspensionReason())
                .isEqualTo(TenantDomainControl.SUSPENSION_REASON_MANUAL);

        service.reactivateSuspendedDomainsForTenant(TENANT_ID);

        assertThat(tenantSuspended.getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(tenantSuspended.getSuspensionReason()).isNull();
        assertThat(manuallySuspended.getStatus()).isEqualTo(DomainStatus.SUSPENDED);
        assertThat(manuallySuspended.getSuspensionReason())
                .isEqualTo(TenantDomainControl.SUSPENSION_REASON_MANUAL);
    }

    @Test
    void lateInactiveEventDoesNotSuspendDomainsWhenTenantIsAlreadyActive() {
        TenantConfig activeTenant = new TenantConfig(
                TENANT_ID, "Store", List.of("shop.example.com"), DeploymentMode.SHARED_DB,
                null, "starter", TenantStatus.ACTIVE, Map.of());
        when(tenantRegistry.findById(TENANT_ID)).thenReturn(Optional.of(activeTenant));

        service.suspendAllDomainsIfTenantInactive(TENANT_ID);

        verify(domainRepository, never()).findByTenantIdOrderByDomain(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void inactiveEventSuspendsDomainsWhenTenantIsStillInactive() {
        TenantConfig inactiveTenant = new TenantConfig(
                TENANT_ID, "Store", List.of("shop.example.com"), DeploymentMode.SHARED_DB,
                null, "starter", TenantStatus.INACTIVE, Map.of());
        TenantDomainControl activeDomain = new TenantDomainControl(
                TENANT_ID, "shop.example.com", DomainStatus.ACTIVE,
                "https://shop.pages.dev", TenantDirectoryService.DEFAULT_SHARED_POOL_TARGET_ID, NOW);
        when(tenantRegistry.findById(TENANT_ID)).thenReturn(Optional.of(inactiveTenant));
        when(domainRepository.findByTenantIdOrderByDomain(TENANT_ID)).thenReturn(List.of(activeDomain));

        service.suspendAllDomainsIfTenantInactive(TENANT_ID);

        assertThat(activeDomain.getStatus()).isEqualTo(DomainStatus.SUSPENDED);
        assertThat(activeDomain.getSuspensionReason())
                .isEqualTo(TenantDomainControl.SUSPENSION_REASON_TENANT_DEACTIVATED);
    }
}
