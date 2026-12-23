package com.rafaga.backend.catalog.application.service;

import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductPriceTier;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.catalog.domain.model.ProductVariant;
import com.rafaga.backend.catalog.domain.model.VariantStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

public record ProductView(
        UUID id,
        String sku,
        String name,
        String slug,
        String description,
        BigDecimal basePrice,
        BigDecimal compareAtPrice,
        ProductStatus status,
        Set<UUID> categoryIds,
        List<VariantView> variants,
        List<PriceTierView> priceTiers,
        Instant createdAt,
        Instant updatedAt,
        String primaryImageUrl,
        boolean featured,
        Integer featuredOrder) {

    public ProductView(
            UUID id,
            String sku,
            String name,
            String description,
            BigDecimal basePrice,
            ProductStatus status,
            Set<UUID> categoryIds,
            List<VariantView> variants,
            Instant createdAt,
            Instant updatedAt) {
        this(id, sku, name, null, description, basePrice, null, status, categoryIds, variants,
                List.of(), createdAt, updatedAt, null, false, null);
    }

    public ProductView(
            UUID id,
            String sku,
            String name,
            String description,
            BigDecimal basePrice,
            ProductStatus status,
            Set<UUID> categoryIds,
            List<VariantView> variants,
            Instant createdAt,
            Instant updatedAt,
            String primaryImageUrl) {
        this(id, sku, name, null, description, basePrice, null, status, categoryIds, variants,
                List.of(), createdAt, updatedAt, primaryImageUrl, false, null);
    }

    public ProductView(
            UUID id,
            String sku,
            String name,
            String description,
            BigDecimal basePrice,
            ProductStatus status,
            Set<UUID> categoryIds,
            List<VariantView> variants,
            Instant createdAt,
            Instant updatedAt,
            String primaryImageUrl,
            boolean featured) {
        this(id, sku, name, null, description, basePrice, null, status, categoryIds, variants,
                List.of(), createdAt, updatedAt, primaryImageUrl, featured, null);
    }

    public static ProductView from(Product product) {
        return from(product, null);
    }

    public static ProductView from(Product product, String primaryImageUrl) {
        return new ProductView(
                product.getId(),
                product.getSku(),
                product.getName(),
                product.getSlug(),
                product.getDescription(),
                product.getBasePrice(),
                product.getCompareAtPrice(),
                product.getStatus(),
                product.getCategories().stream().map(category -> category.getId()).collect(Collectors.toSet()),
                product.getVariants().stream().map(VariantView::from).collect(Collectors.toCollection(ArrayList::new)),
                product.getPriceTiers().stream().map(PriceTierView::from).collect(Collectors.toCollection(ArrayList::new)),
                product.getCreatedAt(),
                product.getUpdatedAt(),
                primaryImageUrl,
                product.isFeatured(),
                product.getFeaturedOrder());
    }

    public boolean isPurchasable() {
        return status == ProductStatus.ACTIVE;
    }

    public boolean isActive() {
        return status == ProductStatus.ACTIVE;
    }

    public record VariantView(UUID id, String sku, String name, Map<String, String> attributes,
            BigDecimal priceAdjustment, VariantStatus status) {
        public boolean isPurchasable() {
            return status == VariantStatus.ACTIVE;
        }

        static VariantView from(ProductVariant variant) {
            return new VariantView(variant.getId(), variant.getSku(), variant.getName(),
                    variant.getAttributes(), variant.getPriceAdjustment(), variant.getStatus());
        }
    }

    public record PriceTierView(
            UUID id,
            String tierCode,
            String label,
            int minQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent) {
        static PriceTierView from(ProductPriceTier tier) {
            return new PriceTierView(
                    tier.getId(),
                    tier.getTierCode(),
                    tier.getLabel(),
                    tier.getMinQuantity(),
                    tier.getUnitPrice(),
                    tier.getDiscountPercent());
        }
    }
}
