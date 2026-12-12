package com.rafaga.backend.catalog.application.service.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.catalog.application.service.CategoryService;
import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(StorefrontCatalogCacheTest.TestCacheConfig.class)
@Execution(ExecutionMode.SAME_THREAD)
class StorefrontCatalogCacheTest {
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @Autowired
    private StorefrontCatalogService storefrontCatalogService;

    @Autowired
    private ProductService productService;

    @Autowired
    private CatalogStore store;

    @Autowired
    private StorefrontProductImageLookup imageLookup;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        clearInvocations(store, imageLookup);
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
    void cachesProductListingsPerTenantAndEvictsOnProductCreation() throws Exception {
        UUID productAId = UUID.randomUUID();
        UUID productBId = UUID.randomUUID();

        Product productA = new Product("tenant-a", "SKU-A", "Laptop A", "Desc A", BigDecimal.valueOf(1000), NOW);
        setField(productA, "id", productAId);
        setField(productA, "status", ProductStatus.ACTIVE);

        Product productB = new Product("tenant-b", "SKU-B", "Laptop B", "Desc B", BigDecimal.valueOf(2000), NOW);
        setField(productB, "id", productBId);
        setField(productB, "status", ProductStatus.ACTIVE);

        PageRequest pageable = PageRequest.of(0, 20);
        when(store.findActiveProducts("tenant-a", pageable)).thenReturn(new PageImpl<>(List.of(productA), pageable, 1));
        when(store.findActiveProducts("tenant-b", pageable)).thenReturn(new PageImpl<>(List.of(productB), pageable, 1));
        when(imageLookup.findByProductIds(any())).thenReturn(Map.of());

        TenantContext.setCurrentTenantId("tenant-a");
        Page<StorefrontProductResponse> firstA = storefrontCatalogService.listProducts(pageable);
        Page<StorefrontProductResponse> secondA = storefrontCatalogService.listProducts(pageable);
        assertThat(firstA.getContent()).extracting(StorefrontProductResponse::name).containsExactly("Laptop A");
        assertThat(secondA.getContent()).extracting(StorefrontProductResponse::name).containsExactly("Laptop A");
        verify(store, times(1)).findActiveProducts("tenant-a", pageable);

        TenantContext.setCurrentTenantId("tenant-b");
        Page<StorefrontProductResponse> firstB = storefrontCatalogService.listProducts(pageable);
        assertThat(firstB.getContent()).extracting(StorefrontProductResponse::name).containsExactly("Laptop B");
        verify(store, times(1)).findActiveProducts("tenant-b", pageable);

        // Creating a product must evict storefront-product-lists so subsequent list calls hit the store again
        TenantContext.setCurrentTenantId("tenant-a");
        when(store.findProductBySku("SKU-NEW", "tenant-a")).thenReturn(Optional.empty());
        when(store.saveProduct(any(Product.class))).thenAnswer(inv -> {
            Product saved = inv.getArgument(0);
            setField(saved, "id", UUID.randomUUID());
            return saved;
        });
        productService.createProduct(new CreateProduct(
                "SKU-NEW", "New Laptop", "Desc", BigDecimal.valueOf(1500), Set.of(), List.of()));

        storefrontCatalogService.listProducts(pageable);
        verify(store, times(2)).findActiveProducts("tenant-a", pageable);
    }

    @Test
    void cachesProductDetailPerTenantAndEvictsOnDelete() throws Exception {
        UUID productId = UUID.randomUUID();
        Product productA = new Product("tenant-a", "SKU-A", "Mouse A", "Desc", BigDecimal.valueOf(50), NOW);
        setField(productA, "id", productId);
        setField(productA, "status", ProductStatus.ACTIVE);

        when(store.findActiveProduct(productId, "tenant-a")).thenReturn(Optional.of(productA));
        when(store.findProduct(productId, "tenant-a")).thenReturn(Optional.of(productA));
        when(imageLookup.findByProductIds(eq(List.of(productId)))).thenReturn(Map.of());

        TenantContext.setCurrentTenantId("tenant-a");
        assertThat(storefrontCatalogService.getProductById(productId).name()).isEqualTo("Mouse A");
        assertThat(storefrontCatalogService.getProductById(productId).name()).isEqualTo("Mouse A");
        verify(store, times(1)).findActiveProduct(productId, "tenant-a");

        productService.deleteProduct(productId);

        storefrontCatalogService.getProductById(productId);
        verify(store, times(2)).findActiveProduct(productId, "tenant-a");
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    static class TestCacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(
                    "products",
                    "categories",
                    "storefront-products",
                    "storefront-categories",
                    "storefront-product-lists");
        }

        @Bean
        CatalogStore catalogStore() {
            return mock(CatalogStore.class);
        }

        @Bean
        StorefrontProductImageLookup imageLookup() {
            return mock(StorefrontProductImageLookup.class);
        }

        @Bean
        ApplicationEventPublisher eventPublisher() {
            return mock(ApplicationEventPublisher.class);
        }

        @Bean
        CategoryService categoryService(CatalogStore store) {
            return new CategoryService(store);
        }

        @Bean
        StorefrontProductListCache productListCache() {
            return new StorefrontProductListCache();
        }

        @Bean
        StorefrontCatalogService storefrontCatalogService(
                CatalogStore store,
                CategoryService categoryService,
                StorefrontProductImageLookup imageLookup,
                StorefrontProductListCache productListCache) {
            return new StorefrontCatalogService(store, categoryService, imageLookup, productListCache);
        }

        @Bean
        ProductService productService(CatalogStore store, ApplicationEventPublisher events) {
            return new ProductService(store, events);
        }
    }
}
