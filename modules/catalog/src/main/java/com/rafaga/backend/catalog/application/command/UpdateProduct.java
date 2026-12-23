package com.rafaga.backend.catalog.application.command;

import com.rafaga.backend.catalog.domain.model.ProductStatus;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record UpdateProduct(
        String name,
        String description,
        BigDecimal basePrice,
        ProductStatus status,
        Set<UUID> categoryIds,
        Boolean featured,
        String slug,
        BigDecimal compareAtPrice,
        Integer featuredOrder,
        List<CreateProduct.PriceTier> priceTiers) {

    public UpdateProduct(String name, String description, BigDecimal basePrice,
            ProductStatus status, Set<UUID> categoryIds) {
        this(name, description, basePrice, status, categoryIds, null, null, null, null, null);
    }

    public UpdateProduct(String name, String description, BigDecimal basePrice,
            ProductStatus status, Set<UUID> categoryIds, Boolean featured) {
        this(name, description, basePrice, status, categoryIds, featured, null, null, null, null);
    }

    public UpdateProduct {
        if (categoryIds != null) {
            categoryIds = Set.copyOf(categoryIds);
        }
        if (priceTiers != null) {
            priceTiers = List.copyOf(priceTiers);
        }
    }
}
