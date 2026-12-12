package com.rafaga.backend.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.inventory.application.port.StockStore;
import com.rafaga.backend.inventory.domain.model.StockLevel;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(StockAvailabilityCacheTest.TestCacheConfig.class)
@Execution(ExecutionMode.SAME_THREAD)
class StockAvailabilityCacheTest {
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @Autowired
    private StockService stockService;

    @Autowired
    private StockStore store;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        clearInvocations(store);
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
    void cachesAvailabilityPerTenantAndEvictsOnlyMutatedProduct() {
        UUID productId = UUID.randomUUID();

        StockLevel levelA = new StockLevel("tenant-a", productId, null, NOW);
        levelA.adjust(10, NOW);
        StockLevel levelB = new StockLevel("tenant-b", productId, null, NOW);
        levelB.adjust(25, NOW);

        when(store.findLevelsForProducts("tenant-a", List.of(productId))).thenReturn(List.of(levelA));
        when(store.findLevelsForProducts("tenant-b", List.of(productId))).thenReturn(List.of(levelB));
        when(store.lockLevel("tenant-a", productId, null)).thenReturn(Optional.of(levelA));
        when(store.saveLevel(any(StockLevel.class))).thenAnswer(inv -> inv.getArgument(0));

        // Warm cache for both tenants with the same productId
        TenantContext.setCurrentTenantId("tenant-a");
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(10);
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(10);
        verify(store, times(1)).findLevelsForProducts("tenant-a", List.of(productId));

        TenantContext.setCurrentTenantId("tenant-b");
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(25);
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(25);
        verify(store, times(1)).findLevelsForProducts("tenant-b", List.of(productId));

        // Adjusting stock for tenant-a evicts tenant-a only
        TenantContext.setCurrentTenantId("tenant-a");
        stockService.adjustStock(productId, null, 5, "Restock");
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(15);
        verify(store, times(2)).findLevelsForProducts("tenant-a", List.of(productId));

        // tenant-b remains cached
        TenantContext.setCurrentTenantId("tenant-b");
        assertThat(stockService.getProductStockSummary(productId).baseAvailable()).isEqualTo(25);
        verify(store, times(1)).findLevelsForProducts("tenant-b", List.of(productId));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    static class TestCacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("product-availability");
        }

        @Bean
        StockStore stockStore() {
            return mock(StockStore.class);
        }

        @Bean
        ApplicationEventPublisher eventPublisher() {
            return mock(ApplicationEventPublisher.class);
        }

        @Bean
        StockService stockService(
                StockStore store,
                ApplicationEventPublisher events) {
            ProductService products = mock(ProductService.class);
            when(products.getProductById(any(UUID.class))).thenAnswer(inv -> new ProductView(
                    inv.getArgument(0), "SKU-1", "Item", "Desc", BigDecimal.TEN, ProductStatus.ACTIVE,
                    Set.of(), List.of(), NOW, NOW, null));
            return new StockService(store, products, events, Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
