package com.rafaga.backend.media.infrastructure.web;

import com.rafaga.backend.common.application.PageResponse;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.media.application.dto.MediaAdminSummary;
import com.rafaga.backend.media.application.dto.MediaQuotaResponse;
import com.rafaga.backend.media.application.service.MediaService;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Read-only platform administration. Every database read is executed under RLS. */
@RestController
@RequestMapping("/api/admin")
public class MediaAdminController {

    private final TenantRegistry tenantRegistry;
    private final MediaService mediaService;

    public MediaAdminController(TenantRegistry tenantRegistry, MediaService mediaService) {
        this.tenantRegistry = tenantRegistry;
        this.mediaService = mediaService;
    }

    @GetMapping("/media/overview")
    public PageResponse<TenantSummaryResponse> overview(
            @RequestParam(name = "page", defaultValue = "0") @Min(0) int page,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        List<TenantConfig> tenants = tenantRegistry.findAll().stream()
            .sorted(Comparator.comparing(TenantConfig::tenantId))
            .toList();
        PageResponse<TenantConfig> sliced = PageResponse.slice(tenants, page, size);
        List<TenantSummaryResponse> content = sliced.content().stream()
            .map(tenant -> inTenant(tenant.tenantId(), () ->
                TenantSummaryResponse.from(tenant, mediaService.getAdminSummary())))
            .toList();
        return new PageResponse<>(
                content,
                sliced.totalElements(),
                sliced.totalPages(),
                sliced.number(),
                sliced.size(),
                sliced.first(),
                sliced.last());
    }

    @GetMapping("/tenants/{tenantId}/media/summary")
    public TenantSummaryResponse tenantSummary(@PathVariable("tenantId") String tenantId) {
        TenantConfig tenant = tenantRegistry.findById(tenantId)
            .orElseThrow(() -> tenantNotFound(tenantId));
        return inTenant(tenantId, () -> TenantSummaryResponse.from(tenant, mediaService.getAdminSummary()));
    }

    private <T> T inTenant(String tenantId, Supplier<T> action) {
        return TenantContext.callAs(tenantId, action);
    }

    public record TenantSummaryResponse(
            String tenantId,
            String tenantName,
            Map<AssetStatus, Long> assetsByStatus,
            MediaQuotaResponse quota,
            List<FailureResponse> recentFailures,
            List<PendingCleanupResponse> pendingCleanupAssets) {
        static TenantSummaryResponse from(TenantConfig tenant, MediaAdminSummary summary) {
            return new TenantSummaryResponse(
                tenant.tenantId(), tenant.name(), summary.assetsByStatus(), MediaQuotaResponse.from(summary.quota()),
                summary.recentFailures().stream().map(FailureResponse::from).toList(),
                summary.pendingCleanupAssets().stream().map(PendingCleanupResponse::from).toList());
        }
    }

    public record FailureResponse(String assetId, String code, String reason, Instant failedAt) {
        static FailureResponse from(MediaAdminSummary.FailedAsset asset) {
            return new FailureResponse(asset.id().toString(), asset.failureCode(), asset.failureReason(), asset.failedAt());
        }
    }

    public record PendingCleanupResponse(String assetId, Instant deleteRequestedAt) {
        static PendingCleanupResponse from(MediaAdminSummary.PendingCleanupAsset asset) {
            return new PendingCleanupResponse(asset.id().toString(), asset.deleteRequestedAt());
        }
    }

    private ResponseStatusException tenantNotFound(String tenantId) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found: " + tenantId);
    }
}
