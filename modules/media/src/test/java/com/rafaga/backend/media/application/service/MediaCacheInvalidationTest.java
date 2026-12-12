package com.rafaga.backend.media.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.dto.ProductImageDto;
import com.rafaga.backend.media.application.port.out.CatalogPort;
import com.rafaga.backend.media.application.port.out.MediaRepository;
import com.rafaga.backend.media.application.port.out.ObjectStorage;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.ProductImage;
import com.rafaga.backend.media.domain.service.ImageProcessor;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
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
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

@SpringJUnitConfig(MediaCacheInvalidationTest.TestCacheConfig.class)
@Execution(ExecutionMode.SAME_THREAD)
class MediaCacheInvalidationTest {
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @Autowired
    private MediaService mediaService;

    @Autowired
    private MediaRepository repository;

    @Autowired
    private CatalogPort catalogPort;

    @Autowired
    private CacheManager cacheManager;

    @BeforeEach
    void setUp() {
        clearInvocations(repository, catalogPort);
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
    void cachesBrandingPerTenantAndAssetTypeAndEvictsOnClear() {
        UUID logoId = UUID.randomUUID();
        MediaAsset logo = readyAsset(logoId, "tenant-a", AssetType.LOGO);
        when(repository.findActiveBranding("tenant-a", AssetType.LOGO)).thenReturn(Optional.of(logo));

        TenantContext.setCurrentTenantId("tenant-a");
        MediaAssetDto first = mediaService.getActiveBranding(AssetType.LOGO);
        MediaAssetDto second = mediaService.getActiveBranding(AssetType.LOGO);
        assertThat(first.id()).isEqualTo(logoId);
        assertThat(second.id()).isEqualTo(logoId);
        verify(repository, times(1)).findActiveBranding("tenant-a", AssetType.LOGO);

        mediaService.clearBrandingAsset(AssetType.LOGO);

        mediaService.getActiveBranding(AssetType.LOGO);
        verify(repository, times(3)).findActiveBranding("tenant-a", AssetType.LOGO); // initial + clear + post-evict read
    }

    @Test
    void cachesEmptyBrandingSnapshotEvenWhenLogoAndBannerAreNull() {
        when(repository.findActiveBranding("tenant-a", AssetType.LOGO)).thenReturn(Optional.empty());
        when(repository.findActiveBranding("tenant-a", AssetType.BANNER)).thenReturn(Optional.empty());

        TenantContext.setCurrentTenantId("tenant-a");
        var first = mediaService.getActiveBrandingSnapshot();
        var second = mediaService.getActiveBrandingSnapshot();
        assertThat(first.logo()).isNull();
        assertThat(first.banner()).isNull();
        assertThat(second).isEqualTo(first);
        verify(repository, times(1)).findActiveBranding("tenant-a", AssetType.LOGO);
        verify(repository, times(1)).findActiveBranding("tenant-a", AssetType.BANNER);

        mediaService.clearBrandingAsset(AssetType.LOGO);
        mediaService.getActiveBrandingSnapshot();
        verify(repository, times(3)).findActiveBranding("tenant-a", AssetType.LOGO); // initial + clear + post-evict
        verify(repository, times(2)).findActiveBranding("tenant-a", AssetType.BANNER); // initial + post-evict
    }

    @Test
    void cachesProductImagesAndEvictsCatalogCachesOnAssociation() {
        UUID productId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        UUID productImageId = UUID.randomUUID();

        MediaAsset asset = readyAsset(assetId, "tenant-a", AssetType.PRODUCT);
        ProductImage image = new ProductImage(productImageId, "tenant-a", productId, assetId, 0, true, NOW);

        when(repository.findByProductIdOrderByPosition(productId, "tenant-a")).thenReturn(List.of(image));
        when(repository.findByIds(any(), any())).thenReturn(java.util.Map.of(assetId, asset));
        when(repository.findById(assetId, "tenant-a")).thenReturn(Optional.of(asset));
        when(repository.findByProductId(productId, "tenant-a")).thenReturn(List.of(image));
        when(catalogPort.productExists(productId, "tenant-a")).thenReturn(true);
        when(repository.saveProductImage(any(ProductImage.class))).thenAnswer(inv -> inv.getArgument(0));

        // Seed storefront caches to verify cross-cache eviction when images change
        String productCacheKey = "tenant-a:" + productId;
        cacheManager.getCache("storefront-products").put(productCacheKey, "cached-product");
        cacheManager.getCache("products").put(productCacheKey, "cached-admin-product");
        cacheManager.getCache("storefront-product-lists").put("tenant-a::::0:20:UNSORTED", "cached-list");

        TenantContext.setCurrentTenantId("tenant-a");
        List<ProductImageDto> first = mediaService.listProductImages(productId);
        List<ProductImageDto> second = mediaService.listProductImages(productId);
        assertThat(first).hasSize(1);
        assertThat(second).hasSize(1);
        verify(repository, times(1)).findByProductIdOrderByPosition(productId, "tenant-a");

        mediaService.associateToProduct(assetId, productId, 1, false);

        assertThat(cacheManager.getCache("storefront-products").get(productCacheKey)).isNull();
        assertThat(cacheManager.getCache("products").get(productCacheKey)).isNull();
        assertThat(cacheManager.getCache("storefront-product-lists").get("tenant-a::::0:20:UNSORTED")).isNull();

        mediaService.listProductImages(productId);
        verify(repository, times(2)).findByProductIdOrderByPosition(productId, "tenant-a");
    }

    private static MediaAsset readyAsset(UUID id, String tenantId, AssetType type) {
        return MediaAsset.fromDb(
                id,
                tenantId,
                null,
                null,
                1024L,
                "image/webp",
                type,
                NOW,
                "tenants/" + tenantId + "/assets/" + id + ".webp",
                "image/webp",
                1024L,
                800,
                600,
                AssetStatus.READY,
                null,
                null,
                NOW,
                null,
                null);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching(proxyTargetClass = true)
    static class TestCacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager(
                    "tenant-branding",
                    "product-images",
                    "products",
                    "storefront-products",
                    "storefront-product-lists");
        }

        @Bean
        MediaRepository mediaRepository() {
            return mock(MediaRepository.class);
        }

        @Bean
        ObjectStorage objectStorage() {
            return mock(ObjectStorage.class);
        }

        @Bean
        ImageProcessor imageProcessor() {
            return mock(ImageProcessor.class);
        }

        @Bean
        CatalogPort catalogPort() {
            return mock(CatalogPort.class);
        }

        @Bean
        MediaService mediaService(
                MediaRepository repository,
                ObjectStorage objectStorage,
                ImageProcessor imageProcessor,
                CatalogPort catalogPort) {
            return new MediaService(repository, objectStorage, imageProcessor, catalogPort,
                    Clock.fixed(NOW, ZoneOffset.UTC));
        }
    }
}
