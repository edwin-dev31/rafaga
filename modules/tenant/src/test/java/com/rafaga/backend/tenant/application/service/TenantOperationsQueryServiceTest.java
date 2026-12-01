package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.TenantOperationsQuery;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetCapacity;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetStatus;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControl;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControlRepository;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TenantOperationsQueryServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");

    @Test
    void platformSummaryCountsTargetsAndDomainStatuses() {
        DeploymentTargetRepository targetRepo = mock(DeploymentTargetRepository.class);
        TenantDomainControlRepository domainRepo = mock(TenantDomainControlRepository.class);

        DeploymentTargetEntity healthy = new DeploymentTargetEntity(
                "t-1", DeploymentTargetType.SHARED_POOL, "https", "https://shared", "/health", NOW);
        healthy.mark(DeploymentTargetStatus.HEALTHY, DeploymentTargetCapacity.AVAILABLE, NOW);

        DeploymentTargetEntity unhealthy = new DeploymentTargetEntity(
                "t-2", DeploymentTargetType.DEDICATED_INSTANCE, "https", "https://ded-1", "/health", NOW);
        unhealthy.mark(DeploymentTargetStatus.UNHEALTHY, DeploymentTargetCapacity.FULL, NOW);

        DeploymentTargetEntity draining = new DeploymentTargetEntity(
                "t-3", DeploymentTargetType.DEDICATED_INSTANCE, "https", "https://ded-2", "/health", NOW);
        draining.mark(DeploymentTargetStatus.DRAINING, DeploymentTargetCapacity.AVAILABLE, NOW);

        when(targetRepo.findAll()).thenReturn(List.of(healthy, unhealthy, draining));

        TenantDomainControl active1 = new TenantDomainControl(
                "acme", "shop.acme.com", DomainStatus.ACTIVE, "https://shop.acme.com", "t-1", NOW);
        TenantDomainControl active2 = new TenantDomainControl(
                "beta", "shop.beta.com", DomainStatus.ACTIVE, "https://shop.beta.com", "t-1", NOW);
        TenantDomainControl unknownStatus = new TenantDomainControl(
                "gamma", "shop.gamma.com", null, "https://shop.gamma.com", null, NOW);
        when(domainRepo.findAll()).thenReturn(List.of(active1, active2, unknownStatus));

        TenantOperationsQueryService service = new TenantOperationsQueryService(targetRepo, domainRepo);
        TenantOperationsQuery.PlatformRoutingSummary summary = service.platformSummary();

        assertThat(summary.totalTargets()).isEqualTo(3);
        assertThat(summary.healthyTargets()).isEqualTo(1);
        assertThat(summary.unhealthyTargets()).isEqualTo(1);
        assertThat(summary.drainingTargets()).isEqualTo(1);
        assertThat(summary.saturatedTargets()).isEqualTo(1);
        assertThat(summary.domainCountsByStatus())
                .containsEntry("ACTIVE", 2L)
                .containsEntry("UNKNOWN", 1L);
    }

    @Test
    void tenantSummaryMapsResolvedMissingAndFailedDomains() {
        DeploymentTargetRepository targetRepo = mock(DeploymentTargetRepository.class);
        TenantDomainControlRepository domainRepo = mock(TenantDomainControlRepository.class);

        DeploymentTargetEntity target = new DeploymentTargetEntity(
                "t-1", DeploymentTargetType.SHARED_POOL, "https", "https://shared", "/health", NOW);
        target.mark(DeploymentTargetStatus.HEALTHY, DeploymentTargetCapacity.AVAILABLE, NOW);
        when(targetRepo.findAll()).thenReturn(List.of(target));

        TenantDomainControl healthyDomain = new TenantDomainControl(
                "acme", "a.acme.com", DomainStatus.ACTIVE, "https://a.acme.com", "t-1", NOW);

        TenantDomainControl failedDomain = mock(TenantDomainControl.class);
        when(failedDomain.getDomain()).thenReturn("b.acme.com");
        when(failedDomain.getStatus()).thenReturn(DomainStatus.FAILED);
        when(failedDomain.getTargetId()).thenReturn("t-missing");
        when(failedDomain.getLastFailureCode()).thenReturn("CLOUDFLARE_TIMEOUT");

        TenantDomainControl nullTargetDomain = mock(TenantDomainControl.class);
        when(nullTargetDomain.getDomain()).thenReturn("c.acme.com");
        when(nullTargetDomain.getStatus()).thenReturn(null);
        when(nullTargetDomain.getTargetId()).thenReturn(null);
        when(nullTargetDomain.getLastFailureCode()).thenReturn("   ");

        when(domainRepo.findByTenantIdOrderByDomain("acme"))
                .thenReturn(List.of(healthyDomain, failedDomain, nullTargetDomain));

        TenantOperationsQueryService service = new TenantOperationsQueryService(targetRepo, domainRepo);
        TenantOperationsQuery.TenantRouteOperationsSummary summary = service.tenantSummary("acme");

        assertThat(summary.domains()).hasSize(3);
        assertThat(summary.domains().get(0)).isEqualTo(new TenantOperationsQuery.DomainLifecycleSummary(
                "a.acme.com", "ACTIVE", "t-1", "SHARED_POOL", "HEALTHY", "AVAILABLE", false));
        assertThat(summary.domains().get(1)).isEqualTo(new TenantOperationsQuery.DomainLifecycleSummary(
                "b.acme.com", "FAILED", "t-missing", "UNKNOWN", "UNKNOWN", "UNKNOWN", true));
        assertThat(summary.domains().get(2)).isEqualTo(new TenantOperationsQuery.DomainLifecycleSummary(
                "c.acme.com", "UNKNOWN", null, "UNKNOWN", "UNKNOWN", "UNKNOWN", false));
    }
}
