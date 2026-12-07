package com.rafaga.backend.media.application.service.handler;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.ProductImage;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class MediaAssetMapperTest {
    private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

    @Test
    void mapsExtensionsKeysAndMessagesForAllBranches() {
        assertThat(MediaAssetMapper.extractExtension("image/jpeg")).isEqualTo("jpg");
        assertThat(MediaAssetMapper.extractExtension("image/png")).isEqualTo("png");
        assertThat(MediaAssetMapper.extractExtension("image/webp")).isEqualTo("webp");
        assertThat(MediaAssetMapper.extractExtension("application/octet-stream")).isEqualTo("bin");

        assertThat(MediaAssetMapper.buildConfirmMessage(3, 0, 3)).isNull();
        assertThat(MediaAssetMapper.buildConfirmMessage(0, 2, 2)).contains("Todas las 2");
        assertThat(MediaAssetMapper.buildConfirmMessage(1, 1, 2)).contains("1 de 2");

        assertThat(MediaAssetMapper.buildAssociateMessage(2, 0, 2)).isNull();
        assertThat(MediaAssetMapper.buildAssociateMessage(0, 2, 2)).contains("Ninguna");
        assertThat(MediaAssetMapper.buildAssociateMessage(1, 1, 2)).contains("1 de 2");
    }

    @Test
    void generatesFinalObjectKeysAndDtosForProductAndBrandingAssets() {
        UUID productAssetId = UUID.randomUUID();
        MediaAsset productAsset = new MediaAsset(
                productAssetId, "tenant-1", "upload/key", NOW.plusSeconds(300),
                1024L, "image/webp", AssetType.PRODUCT, NOW);
        assertThat(MediaAssetMapper.cdnUrl(productAsset, "https://img.rafaga.app")).isNull();
        assertThat(MediaAssetMapper.generateFinalObjectKey(productAsset))
                .startsWith("tenants/tenant-1/assets/" + productAssetId + "/")
                .endsWith(".webp");

        productAsset.markReady("tenants/tenant-1/assets/final.webp", 800, 600, 500L, NOW);
        assertThat(MediaAssetMapper.cdnUrl(productAsset, "https://img.rafaga.app"))
                .isEqualTo("https://img.rafaga.app/tenants/tenant-1/assets/final.webp");

        ProductImage productImage = new ProductImage(
                UUID.randomUUID(), "tenant-1", UUID.randomUUID(), productAssetId, 0, true, NOW);
        var piDto = MediaAssetMapper.toProductImageDto(productImage, productAsset, "https://img.rafaga.app");
        assertThat(piDto.isPrimary()).isTrue();
        assertThat(piDto.asset().url()).isEqualTo("https://img.rafaga.app/tenants/tenant-1/assets/final.webp");

        UUID logoId = UUID.randomUUID();
        MediaAsset logoAsset = new MediaAsset(
                logoId, "tenant-1", "upload/logo", NOW.plusSeconds(300),
                1024L, "image/png", AssetType.LOGO, NOW);
        assertThat(MediaAssetMapper.generateFinalObjectKey(logoAsset))
                .startsWith("tenants/tenant-1/branding/logo/" + logoId + "/");

        UUID bannerId = UUID.randomUUID();
        MediaAsset bannerAsset = new MediaAsset(
                bannerId, "tenant-1", "upload/banner", NOW.plusSeconds(300),
                1024L, "image/jpeg", AssetType.BANNER, NOW);
        assertThat(MediaAssetMapper.generateFinalObjectKey(bannerAsset))
                .startsWith("tenants/tenant-1/branding/banner/" + bannerId + "/");
    }
}
