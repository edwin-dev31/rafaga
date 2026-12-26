package com.rafaga.backend.media.application;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.media.application.dto.AssociateBatch;
import com.rafaga.backend.media.application.service.MediaService;
import com.rafaga.backend.media.domain.model.TenantMediaQuota;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Cross-module, super-admin media operations with explicit tenant scoping. */
@Service
public class MediaOperations {
    private final MediaService mediaService;

    public MediaOperations(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    public TenantQuota quotaFor(String tenantId) {
        String previous = TenantContext.isSet() ? TenantContext.getCurrentTenantId() : null;
        TenantContext.setCurrentTenantId(tenantId);
        try {
            TenantMediaQuota quota = mediaService.getQuotaStats();
            return new TenantQuota(quota.maxAssets(), quota.maxStorageBytes(), quota.usedAssets(),
                    quota.usedStorageBytes(), quota.reservedAssets(), quota.reservedBytes());
        } finally {
            if (previous == null) {
                TenantContext.clear();
            } else {
                TenantContext.setCurrentTenantId(previous);
            }
        }
    }

    public AssociationOutcome associateProductImages(UUID productId, List<UUID> assetIds) {
        if (assetIds == null || assetIds.isEmpty()) {
            return new AssociationOutcome(0, 0);
        }
        List<AssociateBatch.Request> reqs = new ArrayList<>(assetIds.size());
        for (int i = 0; i < assetIds.size(); i++) {
            reqs.add(new AssociateBatch.Request(assetIds.get(i), i, i == 0));
        }
        AssociateBatch.Response resp = mediaService.associateToProductBatch(productId, reqs);
        return new AssociationOutcome(resp.summary().associated(), resp.summary().rejected());
    }

    public record TenantQuota(long maxAssets, long maxStorageBytes, long usedAssets,
            long usedStorageBytes, long reservedAssets, long reservedBytes) { }

    public record AssociationOutcome(int associated, int rejected) { }
}
