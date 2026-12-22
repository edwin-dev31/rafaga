package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsJpaRepository;
import com.rafaga.backend.tenant.infrastructure.web.StorefrontSettingsController;
import com.rafaga.backend.tenant.infrastructure.web.TenantSettingsController;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class TenantSettingsSocialLinksTest {

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void savesValidatesAndExposesSocialLinksInAdminAndStorefront() {
        TenantContext.setCurrentTenantId("tenant-social");
        TenantSettingsJpaRepository repo = mock(TenantSettingsJpaRepository.class);
        TenantRegistry registry = mock(TenantRegistry.class);
        Clock fixedClock = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
        TenantSettingsService service = new TenantSettingsService(repo, registry, fixedClock);

        when(registry.findById("tenant-social")).thenReturn(Optional.empty());
        when(repo.findById("tenant-social")).thenReturn(Optional.empty());
        when(repo.saveAndFlush(any(TenantSettingsEntity.class))).thenAnswer(inv -> inv.getArgument(0));

        TenantSettingsController adminController = new TenantSettingsController(service);
        TenantSettingsService.TenantSettingsView saved = adminController.update(
                new TenantSettingsController.UpdateTenantSettingsRequest(
                        "ECOMODA", "COP", "America/Bogota", "atelier@ecomoda.co", "@edwin_dev", "@edwin_dev",
                        "Bogotá", "#111111", "#a67c52",
                        "https://instagram.com/ecomoda.co",
                        "https://facebook.com/ecomoda.co",
                        "https://tiktok.com/@ecomoda.co"));

        assertThat(saved.instagramUrl()).isEqualTo("https://instagram.com/ecomoda.co");
        assertThat(saved.facebookUrl()).isEqualTo("https://facebook.com/ecomoda.co");
        assertThat(saved.tiktokUrl()).isEqualTo("https://tiktok.com/@ecomoda.co");

        assertThatThrownBy(() -> service.updateCurrentSettings(
                new TenantSettingsService.UpdateCommand(
                        "ECOMODA", "COP", "America/Bogota", null, null, null, null, null, null,
                        "javascript:alert(1)", null, null)))
                .isInstanceOf(IllegalArgumentException.class);

        TenantSettingsService mockedService = mock(TenantSettingsService.class);
        when(mockedService.getCurrentSettings()).thenReturn(saved);
        StorefrontSettingsController storefrontController = new StorefrontSettingsController(mockedService);
        var publicRes = storefrontController.get().getBody();
        assertThat(publicRes.instagramUrl()).isEqualTo("https://instagram.com/ecomoda.co");
        assertThat(publicRes.facebookUrl()).isEqualTo("https://facebook.com/ecomoda.co");
        assertThat(publicRes.tiktokUrl()).isEqualTo("https://tiktok.com/@ecomoda.co");
    }
}
