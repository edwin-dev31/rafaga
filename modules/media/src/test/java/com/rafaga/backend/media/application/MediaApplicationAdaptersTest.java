package com.rafaga.backend.media.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.dto.ProductImageDto;
import com.rafaga.backend.media.application.service.MediaService;
import com.rafaga.backend.media.domain.model.TenantMediaQuota;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class MediaApplicationAdaptersTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void mediaOperationsScopesAndRestoresTenantContext() {
        MediaService mediaService = mock(MediaService.class);
        TenantMediaQuota quota = new TenantMediaQuota("acme", 500, 10_000L, 12, 2_000L, 1, 100L);
        when(mediaService.getQuotaStats()).thenAnswer(inv -> {
            assertThat(TenantContext.getCurrentTenantId()).isEqualTo("acme");
            return quota;
        });

        MediaOperations operations = new MediaOperations(mediaService);

        MediaOperations.TenantQuota resultNoPrior = operations.quotaFor("acme");
        assertThat(resultNoPrior.maxAssets()).isEqualTo(500);
        assertThat(resultNoPrior.usedAssets()).isEqualTo(12);
        assertThat(TenantContext.isSet()).isFalse();

        TenantContext.setCurrentTenantId("platform");
        MediaOperations.TenantQuota resultWithPrior = operations.quotaFor("acme");
        assertThat(resultWithPrior.reservedBytes()).isEqualTo(100L);
        assertThat(TenantContext.getCurrentTenantId()).isEqualTo("platform");
    }

    @Test
    void storefrontProductImageLookupMapsProductImageDtos() {
        MediaService mediaService = mock(MediaService.class);
        UUID productId = UUID.randomUUID();
        UUID assetId = UUID.randomUUID();
        MediaAssetDto assetDto = new MediaAssetDto(
                assetId, "https://cdn.rafaga.app/img.webp", "image/webp",
                42_000L, 800, 600, "READY", "PRODUCT_IMAGE", Instant.now().toString());
        ProductImageDto imgDto = new ProductImageDto(UUID.randomUUID(), assetId, assetDto, 0, true);
        when(mediaService.listProductImagesByProductIds(List.of(productId)))
                .thenReturn(Map.of(productId, List.of(imgDto)));

        MediaStorefrontProductImageLookup lookup = new MediaStorefrontProductImageLookup(mediaService);
        Map<UUID, List<StorefrontProductImageLookup.Image>> result = lookup.findByProductIds(List.of(productId));

        assertThat(result).containsKey(productId);
        StorefrontProductImageLookup.Image mapped = result.get(productId).getFirst();
        assertThat(mapped.url()).isEqualTo("https://cdn.rafaga.app/img.webp");
        assertThat(mapped.width()).isEqualTo(800);
        assertThat(mapped.height()).isEqualTo(600);
        assertThat(mapped.position()).isZero();
        assertThat(mapped.primary()).isTrue();
    }
}
