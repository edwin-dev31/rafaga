package com.rafaga.backend.media.application.service.handler;

import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.dto.ProductImageDto;
import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.ProductImage;
import java.util.UUID;

public final class MediaAssetMapper {
    private MediaAssetMapper() {
    }

    public static String cdnUrl(MediaAsset asset, String publicBaseUrl) {
        return asset.getObjectKey() != null ? publicBaseUrl + "/" + asset.getObjectKey() : null;
    }

    public static MediaAssetDto toDto(MediaAsset asset, String publicBaseUrl) {
        return toDtoWithUrl(asset, cdnUrl(asset, publicBaseUrl));
    }

    public static MediaAssetDto toDtoWithUrl(MediaAsset asset, String cdnUrl) {
        return new MediaAssetDto(
                asset.getId(),
                cdnUrl,
                asset.getContentType(),
                asset.getSizeBytes(),
                asset.getWidth(),
                asset.getHeight(),
                asset.getStatus().name(),
                asset.getAssetType().name(),
                asset.getCreatedAt().toString());
    }

    public static ProductImageDto toProductImageDto(ProductImage productImage, MediaAsset asset, String publicBaseUrl) {
        return new ProductImageDto(
                productImage.getId(),
                productImage.getMediaAssetId(),
                toDto(asset, publicBaseUrl),
                productImage.getPosition(),
                productImage.isPrimary());
    }

    public static String generateFinalObjectKey(MediaAsset asset) {
        String ulid = UUID.randomUUID().toString().replace("-", "");
        if (asset.getAssetType() == AssetType.LOGO || asset.getAssetType() == AssetType.BANNER) {
            return "tenants/" + asset.getTenantId() + "/branding/"
                    + asset.getAssetType().name().toLowerCase() + "/" + asset.getId() + "/" + ulid + ".webp";
        }
        return "tenants/" + asset.getTenantId() + "/assets/" + asset.getId() + "/" + ulid + ".webp";
    }

    public static String extractExtension(String contentType) {
        return switch (contentType) {
            case "image/jpeg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> "bin";
        };
    }

    public static String buildConfirmMessage(int ready, int failed, int total) {
        if (failed == 0) {
            return null;
        }
        if (ready == 0) {
            return "Todas las " + total + " imágenes fallaron";
        }
        return ready + " de " + total + " imágenes listas; " + failed + " no se pudo subir";
    }

    public static String buildAssociateMessage(int associated, int rejected, int total) {
        if (rejected == 0) {
            return null;
        }
        if (associated == 0) {
            return "Ninguna imagen se pudo asociar";
        }
        return associated + " de " + total + " imágenes asociadas";
    }
}
