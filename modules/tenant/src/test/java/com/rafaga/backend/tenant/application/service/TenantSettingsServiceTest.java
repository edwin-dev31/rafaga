package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsJpaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TenantSettingsServiceTest {
    private TenantSettingsJpaRepository repository;
    private TenantRegistry registry;
    private TenantSettingsService service;

    @BeforeEach
    void setUp() {
        repository = mock(TenantSettingsJpaRepository.class);
        registry = mock(TenantRegistry.class);
        service = new TenantSettingsService(
                repository,
                registry,
                Clock.fixed(Instant.parse("2026-12-04T12:00:00Z"), ZoneOffset.UTC));
        TenantContext.setCurrentTenantId("tenant-1");
        when(registry.findById("tenant-1")).thenReturn(Optional.of(new TenantConfig(
                "tenant-1", "Tienda Demo", List.of("demo.rafaga.app"),
                DeploymentMode.SHARED_DB, null, "starter", TenantStatus.ACTIVE, Map.of())));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void returnsDefaultSettingsWhenNoneSavedYet() {
        when(repository.findById("tenant-1")).thenReturn(Optional.empty());

        TenantSettingsService.TenantSettingsView view = service.getCurrentSettings();
        assertThat(view.displayName()).isEqualTo("Tienda Demo");
        assertThat(view.currency()).isEqualTo("COP");
        assertThat(view.timezone()).isEqualTo("America/Bogota");
    }

    @Test
    void updatesSettingsAndValidatesCurrencyTimezoneAndHexColors() {
        when(repository.findById("tenant-1")).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any(TenantSettingsEntity.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        TenantSettingsService.TenantSettingsView updated = service.updateCurrentSettings(
                new TenantSettingsService.UpdateCommand(
                        "Mi Tienda", "usd", "America/New_York", "hola@tienda.com",
                        "+573001112233", "+573001112233", "Calle 10", "#0b1f3b", "#ff6b35"));

        assertThat(updated.displayName()).isEqualTo("Mi Tienda");
        assertThat(updated.currency()).isEqualTo("USD");
        assertThat(updated.primaryColor()).isEqualTo("#0B1F3B");
        assertThat(updated.accentColor()).isEqualTo("#FF6B35");
    }

    @Test
    void rejectsInvalidHexColor() {
        assertThatThrownBy(() -> service.updateCurrentSettings(
                new TenantSettingsService.UpdateCommand(
                        "Mi Tienda", "COP", "America/Bogota", null, null, null, null, "not-a-color", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("primaryColor");
    }
}
