package com.rafaga.backend.catalog.application.service.storefront;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Public-facing product summary for the storefront.
 * Intentionally omits tenantId, internal status, audit timestamps, and cost data.
 */
public record StorefrontProductResponse(
        UUID id,
        String sku,
        String name,
        String description,
        BigDecimal price,
        List<CategorySummary> categories,
        List<VariantSummary> variants,
        List<ImageSummary> images,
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
        this(id, sku, name, description, price, categories, variants, images, false);
    }

    public record CategorySummary(String name, String slug) { }

    public record VariantSummary(
            UUID id,
            String sku,
            String name,
            BigDecimal price,
            boolean available) { }

    /** Public image data needed by the storefront; no media or tenant IDs leak. */
    public record ImageSummary(
            String url,
            String contentType,
            Integer width,
            Integer height,
            int position,
            boolean primary) { }
}
