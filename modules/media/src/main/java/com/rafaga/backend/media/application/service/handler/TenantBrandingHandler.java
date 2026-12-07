package com.rafaga.backend.media.application.service.handler;

import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.exception.MediaNotFoundException;
import com.rafaga.backend.media.application.exception.MediaValidationException;
import com.rafaga.backend.media.application.port.out.MediaRepository;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

public final class TenantBrandingHandler {
    private final MediaRepository repository;
    private final MediaUploadHandler uploadHandler;
    private final Clock clock;

    public TenantBrandingHandler(MediaRepository repository, MediaUploadHandler uploadHandler, Clock clock) {
        this.repository = repository;
        this.uploadHandler = uploadHandler;
        this.clock = clock;
    }

    public void clearBrandingAsset(String tenantId, AssetType assetType) {
        if (assetType != AssetType.LOGO && assetType != AssetType.BANNER) {
            throw new MediaValidationException("MEDIA_INVALID_ASSET_TYPE",
                    "Solo se puede eliminar branding de tipo LOGO o BANNER");
        }
        markExistingBrandingPendingDelete(tenantId, assetType);
    }

    public MediaAssetDto setBrandingAsset(
            String tenantId,
            UUID assetId,
            AssetType assetType,
            long maxInputSizeBytes,
            String publicBaseUrl) {
        MediaAsset asset = repository.findById(assetId, tenantId)
                .orElseThrow(() -> new MediaNotFoundException("MediaAsset", assetId));
        if (asset.getAssetType() != assetType) {
            throw new MediaValidationException("MEDIA_ASSET_TYPE_MISMATCH",
                    "El tipo del asset no coincide con el tipo de branding solicitado");
        }

        markExistingBrandingPendingDelete(tenantId, assetType);

        if (asset.getStatus() == AssetStatus.PENDING) {
            uploadHandler.confirmPendingAssetStrict(tenantId, asset, maxInputSizeBytes);
        } else if (asset.getStatus() != AssetStatus.READY) {
            throw new MediaValidationException("MEDIA_ASSET_NOT_READY",
                    "El asset debe estar en estado PENDING o READY para ser usado como branding");
        }

        return MediaAssetMapper.toDto(asset, publicBaseUrl);
    }

    public MediaAssetDto getActiveBranding(String tenantId, AssetType assetType, String publicBaseUrl) {
        return repository.findActiveBranding(tenantId, assetType)
                .map(asset -> MediaAssetMapper.toDto(asset, publicBaseUrl))
                .orElse(null);
    }

    private void markExistingBrandingPendingDelete(String tenantId, AssetType assetType) {
        repository.findActiveBranding(tenantId, assetType).ifPresent(oldAsset -> {
            oldAsset.markPendingDelete(Instant.now(clock));
            repository.save(oldAsset);
        });
    }
}
