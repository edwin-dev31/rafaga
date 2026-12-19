package com.rafaga.backend.media.application.service;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.media.application.dto.AssociateBatch;
import com.rafaga.backend.media.application.dto.ConfirmBatch;
import com.rafaga.backend.media.application.dto.MediaAdminSummary;
import com.rafaga.backend.media.application.dto.MediaAssetDto;
import com.rafaga.backend.media.application.dto.ProductImageDto;
import com.rafaga.backend.media.application.dto.TenantBrandingView;
import com.rafaga.backend.media.application.dto.UploadBatch;
import com.rafaga.backend.media.application.exception.MediaConflictException;
import com.rafaga.backend.media.application.exception.MediaNotFoundException;
import com.rafaga.backend.media.application.exception.MediaValidationException;
import com.rafaga.backend.media.application.port.out.CatalogPort;
import com.rafaga.backend.media.application.port.out.MediaRepository;
import com.rafaga.backend.media.application.port.out.ObjectStorage;
import com.rafaga.backend.media.application.service.handler.MediaAssetMapper;
import com.rafaga.backend.media.application.service.handler.MediaUploadHandler;
import com.rafaga.backend.media.application.service.handler.ProductImageHandler;
import com.rafaga.backend.media.application.service.handler.TenantBrandingHandler;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.AssetType;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.TenantMediaQuota;
import com.rafaga.backend.media.domain.service.ImageProcessor;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediaService {

    static final String PRODUCT_IMAGES_KEY_P0 =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0";
    static final String PRODUCT_IMAGES_KEY_P1 =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p1";
    static final String BRANDING_SNAPSHOT_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':snapshot'";
    static final String BRANDING_KEY_P0 =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0.name()";
    static final String BRANDING_KEY_P1 =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p1.name()";

    private final MediaRepository repository;
    private final MediaUploadHandler uploadHandler;
    private final ProductImageHandler productImageHandler;
    private final TenantBrandingHandler brandingHandler;
    private final Clock clock;

    @Value("${media.upload.presign-expiry-minutes:5}")
    private int presignExpiryMinutes;

    @Value("${media.optimization.max-output-size-bytes:5242880}")
    private long maxOutputSizeBytes;

    @Value("${media.optimization.max-input-size-bytes:10485760}")
    private long maxInputSizeBytes;

    @Value("${media.quota.default-max-assets:500}")
    private long defaultMaxAssets;

    @Value("${media.quota.default-max-storage-bytes:5368709120}")
    private long defaultMaxStorageBytes;

    @Value("${media.r2.public-base-url:https://media.rafaga.com}")
    private String publicBaseUrl;

    @Autowired
    public MediaService(
            MediaRepository repository,
            ObjectStorage objectStorage,
            ImageProcessor imageProcessor,
            CatalogPort catalogPort) {
        this(repository, objectStorage, imageProcessor, catalogPort, Clock.systemUTC());
    }

    MediaService(
            MediaRepository repository,
            ObjectStorage objectStorage,
            ImageProcessor imageProcessor,
            CatalogPort catalogPort,
            Clock clock) {
        this.repository = repository;
        this.clock = clock;
        this.uploadHandler = new MediaUploadHandler(repository, objectStorage, imageProcessor, clock);
        this.productImageHandler = new ProductImageHandler(repository, catalogPort, clock);
        this.brandingHandler = new TenantBrandingHandler(repository, uploadHandler, clock);
    }

    @Transactional(readOnly = true)
    public MediaAdminSummary getAdminSummary() {
        String tenantId = TenantContext.getCurrentTenantId();
        EnumMap<AssetStatus, Long> assetsByStatus = new EnumMap<>(AssetStatus.class);
        List<MediaAsset> failed = List.of();
        List<MediaAsset> pendingCleanup = List.of();

        for (AssetStatus status : AssetStatus.values()) {
            List<MediaAsset> assets = repository.findByTenantAndStatus(tenantId, status);
            assetsByStatus.put(status, (long) assets.size());
            if (status == AssetStatus.FAILED) {
                failed = assets;
            } else if (status == AssetStatus.PENDING_DELETE) {
                pendingCleanup = assets;
            }
        }

        List<MediaAdminSummary.FailedAsset> recentFailures = failed.stream()
                .sorted(Comparator.comparing(MediaAsset::getUpdatedAt).reversed())
                .limit(20)
                .map(asset -> new MediaAdminSummary.FailedAsset(
                        asset.getId(), asset.getFailureCode(), asset.getFailureReason(), asset.getUpdatedAt()))
                .toList();
        List<MediaAdminSummary.PendingCleanupAsset> cleanupAssets = pendingCleanup.stream()
                .sorted(Comparator.comparing(MediaAsset::getDeleteRequestedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(20)
                .map(asset -> new MediaAdminSummary.PendingCleanupAsset(asset.getId(), asset.getDeleteRequestedAt()))
                .toList();

        return new MediaAdminSummary(
                repository.getQuota(tenantId), Map.copyOf(assetsByStatus), recentFailures, cleanupAssets);
    }

    @Transactional
    public UploadBatch.Response requestUploadBatch(List<UploadBatch.Request> items) {
        return uploadHandler.requestUploadBatch(
                TenantContext.getCurrentTenantId(), items, presignExpiryMinutes, maxOutputSizeBytes);
    }

    @Transactional
    public ConfirmBatch.Response confirmUploadBatch(List<UUID> assetIds) {
        return uploadHandler.confirmUploadBatch(
                TenantContext.getCurrentTenantId(), assetIds, maxInputSizeBytes, maxOutputSizeBytes, publicBaseUrl);
    }

    @Transactional
    public void deleteAsset(UUID assetId) {
        String tenantId = TenantContext.getCurrentTenantId();
        MediaAsset asset = requireAsset(assetId, tenantId);
        if (repository.existsByMediaAssetId(assetId, tenantId)) {
            throw new MediaConflictException("MEDIA_ASSET_IN_USE",
                    "El asset está asociado a productos y no puede eliminarse");
        }
        asset.markPendingDelete(Instant.now(clock));
        repository.save(asset);
    }

    @Transactional
    public MediaAssetDto cancelDeletion(UUID assetId) {
        String tenantId = TenantContext.getCurrentTenantId();
        MediaAsset asset = requireAsset(assetId, tenantId);
        asset.cancelDeletion(Instant.now(clock));
        repository.save(asset);
        return MediaAssetMapper.toDto(asset, publicBaseUrl);
    }

    @Transactional(readOnly = true)
    public MediaAssetDto getAsset(UUID assetId) {
        MediaAsset asset = requireAsset(assetId, TenantContext.getCurrentTenantId());
        return MediaAssetMapper.toDto(asset, publicBaseUrl);
    }

    @Transactional(readOnly = true)
    public List<MediaAssetDto> listAssets(AssetStatus status) {
        String tenantId = TenantContext.getCurrentTenantId();
        List<MediaAsset> assets;
        if (status != null) {
            assets = repository.findByTenantAndStatus(tenantId, status);
        } else {
            assets = new ArrayList<>();
            for (AssetStatus s : AssetStatus.values()) {
                assets.addAll(repository.findByTenantAndStatus(tenantId, s));
            }
        }
        return assets.stream()
                .map(asset -> MediaAssetMapper.toDto(asset, publicBaseUrl))
                .toList();
    }

    @Transactional(readOnly = true)
    public Page<MediaAssetDto> listAssetsPage(
            AssetStatus status,
            AssetType assetType,
            String query,
            Pageable pageable) {
        String normalizedQuery = (query == null || query.isBlank()) ? null : query.trim().toLowerCase(Locale.ROOT);
        List<MediaAssetDto> filtered = listAssets(status).stream()
                .filter(dto -> assetType == null || assetType.name().equals(dto.assetType()))
                .filter(dto -> matchesQuery(dto, normalizedQuery))
                .sorted(Comparator.comparing(MediaAssetDto::createdAt,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        int total = filtered.size();
        int start = (int) Math.min(pageable.getOffset(), total);
        int end = Math.min(start + pageable.getPageSize(), total);
        return new PageImpl<>(filtered.subList(start, end), pageable, total);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"product-images", "products", "storefront-products"}, key = PRODUCT_IMAGES_KEY_P1),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductImageDto associateToProduct(UUID assetId, UUID productId, int position, boolean isPrimary) {
        return productImageHandler.associateToProduct(
                TenantContext.getCurrentTenantId(), assetId, productId, position, isPrimary, publicBaseUrl);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"product-images", "products", "storefront-products"}, key = PRODUCT_IMAGES_KEY_P0),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public AssociateBatch.Response associateToProductBatch(UUID productId, List<AssociateBatch.Request> items) {
        return productImageHandler.associateToProductBatch(TenantContext.getCurrentTenantId(), productId, items);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"product-images", "products", "storefront-products", "storefront-product-lists"},
                    allEntries = true)
    })
    public void dissociateFromProduct(UUID productId, UUID productImageId) {
        productImageHandler.dissociateFromProduct(TenantContext.getCurrentTenantId(), productId, productImageId);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "product-images", key = PRODUCT_IMAGES_KEY_P0, sync = true)
    public List<ProductImageDto> listProductImages(UUID productId) {
        return new ArrayList<>(
                productImageHandler.listProductImages(TenantContext.getCurrentTenantId(), productId, publicBaseUrl));
    }

    @Transactional(readOnly = true)
    public List<ProductImageDto> listStorefrontProductImages(UUID productId) {
        return new ArrayList<>(
                productImageHandler.listStorefrontProductImages(
                        TenantContext.getCurrentTenantId(), productId, publicBaseUrl));
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<ProductImageDto>> listProductImagesByProductIds(Collection<UUID> productIds) {
        return productImageHandler.listProductImagesByProductIds(
                TenantContext.getCurrentTenantId(), productIds, publicBaseUrl);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"product-images", "products", "storefront-products"}, key = PRODUCT_IMAGES_KEY_P0),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public void reorderProductImages(UUID productId, List<ProductImageOrder> orders) {
        productImageHandler.reorderProductImages(TenantContext.getCurrentTenantId(), productId, orders);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "tenant-branding", key = BRANDING_KEY_P0),
            @CacheEvict(cacheNames = "tenant-branding", key = BRANDING_SNAPSHOT_KEY)
    })
    public void clearBrandingAsset(AssetType assetType) {
        brandingHandler.clearBrandingAsset(TenantContext.getCurrentTenantId(), assetType);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = "tenant-branding", key = BRANDING_KEY_P1),
            @CacheEvict(cacheNames = "tenant-branding", key = BRANDING_SNAPSHOT_KEY)
    })
    public MediaAssetDto setBrandingAsset(UUID assetId, AssetType assetType) {
        return brandingHandler.setBrandingAsset(
                TenantContext.getCurrentTenantId(), assetId, assetType, maxInputSizeBytes, publicBaseUrl);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "tenant-branding", key = BRANDING_KEY_P0)
    public MediaAssetDto getActiveBranding(AssetType assetType) {
        return brandingHandler.getActiveBranding(TenantContext.getCurrentTenantId(), assetType, publicBaseUrl);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "tenant-branding", key = BRANDING_SNAPSHOT_KEY, sync = true)
    public TenantBrandingView getActiveBrandingSnapshot() {
        String tenantId = TenantContext.getCurrentTenantId();
        MediaAssetDto logo = brandingHandler.getActiveBranding(tenantId, AssetType.LOGO, publicBaseUrl);
        MediaAssetDto banner = brandingHandler.getActiveBranding(tenantId, AssetType.BANNER, publicBaseUrl);
        return new TenantBrandingView(logo, banner);
    }

    @Transactional(readOnly = true)
    public TenantMediaQuota getQuotaStats() {
        return repository.getQuota(TenantContext.getCurrentTenantId());
    }

    @Transactional
    public TenantMediaQuota updateQuotaLimits(long maxAssets, long maxStorageBytes) {
        if (maxAssets < 0 || maxStorageBytes < 0) {
            throw new MediaValidationException("MEDIA_INVALID_QUOTA_LIMITS",
                    "Los límites de cuota no pueden ser negativos");
        }
        String tenantId = TenantContext.getCurrentTenantId();
        TenantMediaQuota current = repository.getQuota(tenantId);
        if (maxAssets < current.effectiveUsedAssets() || maxStorageBytes < current.effectiveUsedBytes()) {
            throw new MediaValidationException("MEDIA_QUOTA_BELOW_CURRENT_USAGE",
                    "Los límites no pueden quedar por debajo del uso y las reservas actuales");
        }
        return repository.updateQuotaLimits(tenantId, maxAssets, maxStorageBytes);
    }

    private MediaAsset requireAsset(UUID assetId, String tenantId) {
        return repository.findById(assetId, tenantId)
                .orElseThrow(() -> new MediaNotFoundException("MediaAsset", assetId));
    }

    private static boolean matchesQuery(MediaAssetDto dto, String normalizedQuery) {
        if (normalizedQuery == null) {
            return true;
        }
        return (dto.id() != null && dto.id().toString().toLowerCase(Locale.ROOT).contains(normalizedQuery))
                || (dto.url() != null && dto.url().toLowerCase(Locale.ROOT).contains(normalizedQuery))
                || (dto.contentType() != null && dto.contentType().toLowerCase(Locale.ROOT).contains(normalizedQuery));
    }
}
