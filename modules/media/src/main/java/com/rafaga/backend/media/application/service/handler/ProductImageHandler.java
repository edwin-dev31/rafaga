package com.rafaga.backend.media.application.service.handler;

import com.rafaga.backend.media.application.service.ProductImageOrder;

import com.rafaga.backend.media.application.dto.AssociateBatch;
import com.rafaga.backend.media.application.dto.ProductImageDto;
import com.rafaga.backend.media.application.exception.MediaNotFoundException;
import com.rafaga.backend.media.application.exception.MediaValidationException;
import com.rafaga.backend.media.application.port.out.CatalogPort;
import com.rafaga.backend.media.application.port.out.MediaRepository;
import com.rafaga.backend.media.domain.model.AssetStatus;
import com.rafaga.backend.media.domain.model.MediaAsset;
import com.rafaga.backend.media.domain.model.ProductImage;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

public final class ProductImageHandler {
    private final MediaRepository repository;
    private final CatalogPort catalogPort;
    private final Clock clock;

    public ProductImageHandler(MediaRepository repository, CatalogPort catalogPort, Clock clock) {
        this.repository = repository;
        this.catalogPort = catalogPort;
        this.clock = clock;
    }

    public ProductImageDto associateToProduct(
            String tenantId,
            UUID assetId,
            UUID productId,
            int position,
            boolean isPrimary,
            String publicBaseUrl) {
        MediaAsset asset = repository.findById(assetId, tenantId)
                .orElseThrow(() -> new MediaNotFoundException("MediaAsset", assetId));
        if (asset.getStatus() != AssetStatus.READY) {
            throw new MediaValidationException("MEDIA_ASSET_NOT_READY",
                    "La imagen no está lista para publicarse");
        }
        requireProductExists(productId, tenantId);

        ProductImage productImage = new ProductImage(
                UUID.randomUUID(), tenantId, productId, assetId, position, isPrimary, Instant.now(clock));
        repository.saveProductImage(productImage);
        return MediaAssetMapper.toProductImageDto(productImage, asset, publicBaseUrl);
    }

    public AssociateBatch.Response associateToProductBatch(
            String tenantId,
            UUID productId,
            List<AssociateBatch.Request> items) {
        int size = items.size();
        if (size < 1 || size > 8) {
            throw new MediaValidationException("MEDIA_BATCH_SIZE_INVALID",
                    "Batch size must be between 1 and 8, got " + size);
        }
        long primaryCount = items.stream().filter(AssociateBatch.Request::isPrimary).count();
        if (primaryCount > 1) {
            throw new MediaValidationException("MEDIA_MULTIPLE_PRIMARY",
                    "Solo una imagen puede ser primaria en el lote");
        }
        requireProductExists(productId, tenantId);

        List<AssociateBatch.ItemResponse> results = new ArrayList<>();
        int associated = 0;
        int rejected = 0;

        for (AssociateBatch.Request item : items) {
            MediaAsset asset = repository.findById(item.assetId(), tenantId).orElse(null);
            if (asset == null) {
                results.add(new AssociateBatch.ItemResponse(item.assetId(), "REJECTED", null,
                        new AssociateBatch.Error("MEDIA_ASSET_NOT_FOUND", "El asset no existe")));
                rejected++;
                continue;
            }
            if (asset.getStatus() != AssetStatus.READY) {
                results.add(new AssociateBatch.ItemResponse(item.assetId(), "REJECTED", null,
                        new AssociateBatch.Error("MEDIA_ASSET_NOT_READY", "La imagen no está lista para publicarse")));
                rejected++;
                continue;
            }

            UUID imageId = UUID.randomUUID();
            ProductImage productImage = new ProductImage(
                    imageId, tenantId, productId, item.assetId(), item.position(), item.isPrimary(), Instant.now(clock));
            repository.saveProductImage(productImage);
            results.add(new AssociateBatch.ItemResponse(item.assetId(), "ASSOCIATED", imageId, null));
            associated++;
        }

        String message = MediaAssetMapper.buildAssociateMessage(associated, rejected, size);
        return new AssociateBatch.Response(message, results, new AssociateBatch.Summary(size, associated, rejected));
    }

    public void dissociateFromProduct(String tenantId, UUID productId, UUID productImageId) {
        ProductImage image = repository.findProductImage(productImageId, tenantId)
                .filter(pi -> productId.equals(pi.getProductId()))
                .orElseThrow(() -> new MediaNotFoundException("ProductImage", productImageId));
        repository.deleteProductImage(image.getId(), tenantId);
    }

    public List<ProductImageDto> listProductImages(String tenantId, UUID productId, String publicBaseUrl) {
        List<ProductImage> images = repository.findByProductIdOrderByPosition(productId, tenantId);
        if (images.isEmpty()) {
            return List.of();
        }
        Map<UUID, MediaAsset> assetsById = repository.findByIds(
                images.stream().map(ProductImage::getMediaAssetId).collect(Collectors.toSet()),
                tenantId);
        return images.stream()
                .map(pi -> {
                    MediaAsset asset = assetsById.get(pi.getMediaAssetId());
                    return asset != null ? MediaAssetMapper.toProductImageDto(pi, asset, publicBaseUrl) : null;
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    public List<ProductImageDto> listStorefrontProductImages(String tenantId, UUID productId, String publicBaseUrl) {
        if (!catalogPort.activeProductExists(productId, tenantId)) {
            throw new MediaNotFoundException("Product", productId);
        }
        List<ProductImage> images = repository.findByProductIdOrderByPosition(productId, tenantId);
        if (images.isEmpty()) {
            return List.of();
        }
        Map<UUID, MediaAsset> assetsById = repository.findByIds(
                images.stream().map(ProductImage::getMediaAssetId).collect(Collectors.toSet()),
                tenantId);
        return images.stream()
                .map(pi -> {
                    MediaAsset asset = assetsById.get(pi.getMediaAssetId());
                    if (asset == null || asset.getStatus() != AssetStatus.READY || asset.getObjectKey() == null) {
                        return null;
                    }
                    return MediaAssetMapper.toProductImageDto(pi, asset, publicBaseUrl);
                })
                .filter(Objects::nonNull)
                .collect(Collectors.toList());
    }

    public Map<UUID, List<ProductImageDto>> listProductImagesByProductIds(
            String tenantId,
            Collection<UUID> productIds,
            String publicBaseUrl) {
        if (productIds.isEmpty()) {
            return Map.of();
        }
        List<ProductImage> images = repository.findByProductIdsOrderByProductIdAndPosition(productIds, tenantId);
        Map<UUID, MediaAsset> assetsById = repository.findByIds(
                images.stream().map(ProductImage::getMediaAssetId).collect(Collectors.toSet()),
                tenantId);

        Map<UUID, List<ProductImageDto>> imagesByProduct = new LinkedHashMap<>();
        for (ProductImage image : images) {
            MediaAsset asset = assetsById.get(image.getMediaAssetId());
            if (asset == null || asset.getStatus() != AssetStatus.READY || asset.getObjectKey() == null) {
                continue;
            }
            imagesByProduct.computeIfAbsent(image.getProductId(), ignored -> new ArrayList<>())
                    .add(MediaAssetMapper.toProductImageDto(image, asset, publicBaseUrl));
        }
        return imagesByProduct;
    }

    public void reorderProductImages(String tenantId, UUID productId, List<ProductImageOrder> orders) {
        List<ProductImage> images = repository.findByProductIdOrderByPosition(productId, tenantId);
        Map<UUID, ProductImage> imageMap = new HashMap<>();
        for (ProductImage img : images) {
            imageMap.put(img.getId(), img);
        }

        boolean hasExplicitPrimary = orders.stream().anyMatch(ProductImageOrder::isPrimary);
        List<ProductImage> updated = new ArrayList<>(orders.size());
        for (int i = 0; i < orders.size(); i++) {
            ProductImageOrder order = orders.get(i);
            ProductImage img = imageMap.get(order.imageId());
            if (img == null) {
                throw new MediaNotFoundException("ProductImage", order.imageId());
            }
            boolean isPrimary = hasExplicitPrimary ? order.isPrimary() : i == 0;
            updated.add(new ProductImage(
                    img.getId(), img.getTenantId(), img.getProductId(), img.getMediaAssetId(),
                    order.position(), isPrimary, img.getCreatedAt()));
        }

        repository.updateProductImagePositions(updated);
    }

    private void requireProductExists(UUID productId, String tenantId) {
        if (!catalogPort.productExists(productId, tenantId)) {
            throw new MediaValidationException("PRODUCT_NOT_FOUND",
                    "El producto no existe o no pertenece al tenant");
        }
    }
}
