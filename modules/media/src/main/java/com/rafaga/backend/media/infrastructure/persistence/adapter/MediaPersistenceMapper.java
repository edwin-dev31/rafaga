package com.rafaga.backend.media.infrastructure.persistence.adapter;

import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.ProductImage;
import com.rafaga.backend.media.domain.model.TenantMediaQuota;
import com.rafaga.backend.media.infrastructure.persistence.entity.MediaAssetEntity;
import com.rafaga.backend.media.infrastructure.persistence.entity.ProductImageEntity;
import com.rafaga.backend.media.infrastructure.persistence.entity.TenantMediaQuotaEntity;

final class MediaPersistenceMapper {
    private MediaPersistenceMapper() {
    }

    static MediaAssetEntity toJpa(MediaAsset asset) {
        MediaAssetEntity entity = new MediaAssetEntity();
        entity.setId(asset.getId());
        entity.setTenantId(asset.getTenantId());
        entity.setUploadKey(asset.getUploadKey());
        entity.setUploadExpiresAt(asset.getUploadExpiresAt());
        entity.setReservedBytes(asset.getReservedBytes());
        entity.setObjectKey(asset.getObjectKey());
        entity.setDeclaredContentType(asset.getDeclaredContentType());
        entity.setContentType(asset.getContentType());
        entity.setSizeBytes(asset.getSizeBytes());
        entity.setWidth(asset.getWidth());
        entity.setHeight(asset.getHeight());
        entity.setStatus(asset.getStatus().name());
        entity.setAssetType(asset.getAssetType().name());
        entity.setFailureCode(asset.getFailureCode());
        entity.setFailureReason(asset.getFailureReason());
        entity.setCreatedAt(asset.getCreatedAt());
        entity.setUpdatedAt(asset.getUpdatedAt());
        entity.setDeleteRequestedAt(asset.getDeleteRequestedAt());
        entity.setDeletedAt(asset.getDeletedAt());
        return entity;
    }

    static MediaAsset toDomain(MediaAssetEntity entity) {
        return MediaAsset.fromDb(
                entity.getId(),
                entity.getTenantId(),
                entity.getUploadKey(),
                entity.getUploadExpiresAt(),
                entity.getReservedBytes(),
                entity.getDeclaredContentType(),
                AssetType.valueOf(entity.getAssetType()),
                entity.getCreatedAt(),
                entity.getObjectKey(),
                entity.getContentType(),
                entity.getSizeBytes(),
                entity.getWidth(),
                entity.getHeight(),
                AssetStatus.valueOf(entity.getStatus()),
                entity.getFailureCode(),
                entity.getFailureReason(),
                entity.getUpdatedAt(),
                entity.getDeleteRequestedAt(),
                entity.getDeletedAt());
    }

    static TenantMediaQuota toQuota(TenantMediaQuotaEntity entity) {
        return new TenantMediaQuota(
                entity.getTenantId(),
                entity.getMaxAssets(),
                entity.getMaxStorageBytes(),
                entity.getUsedAssets(),
                entity.getUsedStorageBytes(),
                entity.getReservedAssets(),
                entity.getReservedBytes());
    }

    static ProductImageEntity toProductImageJpa(ProductImage productImage) {
        ProductImageEntity entity = new ProductImageEntity();
        entity.setId(productImage.getId());
        entity.setTenantId(productImage.getTenantId());
        entity.setProductId(productImage.getProductId());
        entity.setMediaAssetId(productImage.getMediaAssetId());
        entity.setPosition(productImage.getPosition());
        entity.setPrimary(productImage.isPrimary());
        entity.setCreatedAt(productImage.getCreatedAt());
        return entity;
    }

    static ProductImage toProductImageDomain(ProductImageEntity entity) {
        return new ProductImage(
                entity.getId(),
                entity.getTenantId(),
                entity.getProductId(),
                entity.getMediaAssetId(),
                entity.getPosition(),
                entity.isPrimary(),
                entity.getCreatedAt());
    }
}
