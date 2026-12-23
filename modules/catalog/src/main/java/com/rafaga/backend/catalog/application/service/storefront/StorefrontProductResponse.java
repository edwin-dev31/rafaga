package com.rafaga.backend.catalog.application.service.storefront;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Public-facing product summary for the storefront.
 * Intentionally omits tenantId, internal status, audit timestamps, and cost data.
 */
public record StorefrontProductResponse(
        UUID id,
        String sku,
        String name,
        String slug,
        String description,
        BigDecimal price,
        BigDecimal compareAtPrice,
        boolean available,
        List<CategorySummary> categories,
        List<VariantSummary> variants,
        List<ImageSummary> images,
        List<PriceTierSummary> priceTiers,
        boolean featured) {

    public StorefrontProductResponse(
            UUID id,
            String sku,
            String name,
            String description,
            BigDecimal price,
            List<CategorySummary> categories,
            List<VariantSummary> variants,
            List<ImageSummary> images) {
        this(id, sku, name, null, description, price, null, true, categories, variants, images, List.of(), false);
    }

    public StorefrontProductResponse(
            UUID id,
            String sku,
            String name,
            String description,
            BigDecimal price,
            List<CategorySummary> categories,
            List<VariantSummary> variants,
            List<ImageSummary> images,
            boolean featured) {
        this(id, sku, name, null, description, price, null, true, categories, variants, images, List.of(), featured);
    }

    public record CategorySummary(String name, String slug) { }

    public record VariantSummary(
            UUID id,
            String sku,
            String name,
            Map<String, String> attributes,
            BigDecimal price,
            boolean available) {
        public VariantSummary(
                UUID id,
                String sku,
                String name,
                BigDecimal price,
                boolean available) {
            this(id, sku, name, Map.of(), price, available);
        }
    }

    /** Public image data needed by the storefront; no media or tenant IDs leak. */
    public record ImageSummary(
            String url,
            String contentType,
            Integer width,
            Integer height,
            int position,
            boolean primary) { }

    /** Extensible quantity/segment pricing tier exposed publicly to the storefront. */
    public record PriceTierSummary(
            String tierCode,
            String label,
            int minQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent) { }
}
