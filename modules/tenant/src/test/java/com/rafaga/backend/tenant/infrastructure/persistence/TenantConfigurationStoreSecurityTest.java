package com.rafaga.backend.tenant.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.domain.model.Tenant;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TenantConfigurationStoreSecurityTest {
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private TenantJpaRepository tenantRepository;
    private TenantDomainControlRepository domainControlRepository;
    private FeatureFlagJpaRepository featureFlagRepository;
    private TenantConfigurationStore store;

    @BeforeEach
    void setUp() {
        tenantRepository = mock(TenantJpaRepository.class);
        domainControlRepository = mock(TenantDomainControlRepository.class);
        featureFlagRepository = mock(FeatureFlagJpaRepository.class);
        store = new TenantConfigurationStore(
                tenantRepository, domainControlRepository, featureFlagRepository);
    }

    @Test
    void newTenantOnlyActivatesBootstrapDomainAndMarksAdditionalDomainsRequested() {
        when(tenantRepository.findById("t-new")).thenReturn(Optional.empty());
        when(domainControlRepository.findByTenantIdOrderByDomain("t-new")).thenReturn(List.of());
        when(featureFlagRepository.findAllByTenantId("t-new")).thenReturn(List.of());

        TenantConfig config = new TenantConfig(
                "t-new", "New Store", List.of("new.rafaga.app", "custom.example.com"),
                DeploymentMode.SHARED_DB, null, "starter", TenantStatus.ACTIVE, Map.of());

        store.save(config);

        ArgumentCaptor<TenantDomainControl> captor = ArgumentCaptor.forClass(TenantDomainControl.class);
        verify(domainControlRepository, times(2)).save(captor.capture());
        List<TenantDomainControl> saved = captor.getAllValues();

        assertThat(saved.get(0).getDomain()).isEqualTo("new.rafaga.app");
        assertThat(saved.get(0).getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(saved.get(1).getDomain()).isEqualTo("custom.example.com");
        assertThat(saved.get(1).getStatus()).isEqualTo(DomainStatus.REQUESTED);
    }

    @Test
    void updatingExistingTenantMarksNewlyAddedDomainsAsRequested() {
        Tenant existingTenant = new Tenant(
                "t-existing", "Existing Store", DeploymentMode.SHARED_DB, null,
                "starter", TenantStatus.ACTIVE, NOW);
        TenantDomainControl existingDomain = new TenantDomainControl(
                "t-existing", "existing.rafaga.app", DomainStatus.ACTIVE,
                "https://existing.pages.dev", "shared-pool", NOW);
        when(tenantRepository.findById("t-existing")).thenReturn(Optional.of(existingTenant));
        when(domainControlRepository.findByTenantIdOrderByDomain("t-existing"))
                .thenReturn(List.of(existingDomain));
        when(featureFlagRepository.findAllByTenantId("t-existing")).thenReturn(List.of());

        TenantConfig updated = new TenantConfig(
                "t-existing", "Existing Store", List.of("existing.rafaga.app", "unverified.example.com"),
                DeploymentMode.SHARED_DB, null, "starter", TenantStatus.ACTIVE, Map.of());

        store.save(updated);

        ArgumentCaptor<TenantDomainControl> captor = ArgumentCaptor.forClass(TenantDomainControl.class);
        verify(domainControlRepository, times(1)).save(captor.capture());
        TenantDomainControl added = captor.getValue();

        assertThat(added.getDomain()).isEqualTo("unverified.example.com");
        assertThat(added.getStatus()).isEqualTo(DomainStatus.REQUESTED);
    }
}
