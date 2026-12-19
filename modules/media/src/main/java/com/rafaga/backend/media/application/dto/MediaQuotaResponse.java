package com.rafaga.backend.media.application.dto;

import com.rafaga.backend.media.application.MediaOperations;
import com.rafaga.backend.media.domain.model.TenantMediaQuota;

@org.springframework.modulith.NamedInterface("api")
public record MediaQuotaResponse(
        String tenantId,
        long maxAssets,
        long maxStorageBytes,
        long usedAssets,
        long usedStorageBytes,
        long reservedAssets,
        long reservedBytes,
        long effectiveUsedAssets,
        long effectiveUsedBytes,
        double effectiveAssetUsagePercent,
        double effectiveStorageUsagePercent) {

    public static MediaQuotaResponse from(TenantMediaQuota quota) {
        return new MediaQuotaResponse(
                quota.tenantId(),
                quota.maxAssets(),
                quota.maxStorageBytes(),
                quota.usedAssets(),
                quota.usedStorageBytes(),
                quota.reservedAssets(),
                quota.reservedBytes(),
                quota.effectiveUsedAssets(),
                quota.effectiveUsedBytes(),
                percentage(quota.effectiveUsedAssets(), quota.maxAssets()),
                percentage(quota.effectiveUsedBytes(), quota.maxStorageBytes()));
    }

    public static MediaQuotaResponse from(String tenantId, MediaOperations.TenantQuota quota) {
        long effectiveAssets = quota.usedAssets() + quota.reservedAssets();
        long effectiveBytes = quota.usedStorageBytes() + quota.reservedBytes();
        return new MediaQuotaResponse(
                tenantId,
                quota.maxAssets(),
                quota.maxStorageBytes(),
                quota.usedAssets(),
                quota.usedStorageBytes(),
                quota.reservedAssets(),
                quota.reservedBytes(),
                effectiveAssets,
                effectiveBytes,
                percentage(effectiveAssets, quota.maxAssets()),
                percentage(effectiveBytes, quota.maxStorageBytes()));
    }

    private static double percentage(long value, long limit) {
        return limit == 0 ? 0 : (value * 100.0) / limit;
    }
}
