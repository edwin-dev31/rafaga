package com.rafaga.backend.tenant.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsJpaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(TenantSettingsCacheTest.TestCacheConfig.class)
@Execution(ExecutionMode.SAME_THREAD)
class TenantSettingsCacheTest {
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @Autowired
    private TenantSettingsService settingsService;

    @Autowired
    private TenantSettingsJpaRepository repository;

    @Autowired
    private TenantRegistry tenantRegistry;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        clearInvocations(repository, tenantRegistry);
        cacheManager.getCacheNames().forEach(name -> {
            var cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        });
        TenantContext.clear();
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void cachesSettingsPerTenantAndEvictsOnlyUpdatedTenant() {
        TenantSettingsEntity entityA = new TenantSettingsEntity("tenant-a", "Store A", NOW);
        TenantSettingsEntity entityB = new TenantSettingsEntity("tenant-b", "Store B", NOW);

        when(tenantRegistry.findById("tenant-a")).thenReturn(Optional.empty());
        when(tenantRegistry.findById("tenant-b")).thenReturn(Optional.empty());
        when(repository.findById("tenant-a")).thenReturn(Optional.of(entityA));
        when(repository.findById("tenant-b")).thenReturn(Optional.of(entityB));
        when(repository.saveAndFlush(any(TenantSettingsEntity.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // Warm cache for both tenants
        TenantContext.setCurrentTenantId("tenant-a");
        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store A");
        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store A");
        verify(repository, times(1)).findById("tenant-a");

        TenantContext.setCurrentTenantId("tenant-b");
        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store B");
        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store B");
        verify(repository, times(1)).findById("tenant-b");

        // Updating tenant-a evicts tenant-a only
        TenantContext.setCurrentTenantId("tenant-a");
        settingsService.updateCurrentSettings(new TenantSettingsService.UpdateCommand(
                "Store A Updated", "USD", "America/Bogota", null, null, null, null, "#112233", "#445566"));

        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store A Updated");
        verify(repository, times(3)).findById("tenant-a"); // initial + update + post-evict read

        // tenant-b must remain cached
        TenantContext.setCurrentTenantId("tenant-b");
        assertThat(settingsService.getCurrentSettings().displayName()).isEqualTo("Store B");
        verify(repository, times(1)).findById("tenant-b");
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    static class TestCacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("tenant-settings");
        }

        @Bean
        TenantSettingsJpaRepository repository() {
            return mock(TenantSettingsJpaRepository.class);
        }

        @Bean
        TenantRegistry tenantRegistry() {
            return mock(TenantRegistry.class);
        }

        @Bean
        TenantSettingsService settingsService(
                TenantSettingsJpaRepository repository,
                TenantRegistry tenantRegistry) {
            return new TenantSettingsService(repository, tenantRegistry, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
