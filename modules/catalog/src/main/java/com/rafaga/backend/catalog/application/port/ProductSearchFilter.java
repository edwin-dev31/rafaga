package com.rafaga.backend.catalog.application.port;

import com.rafaga.backend.catalog.domain.model.ProductStatus;
import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

public record ProductSearchFilter(
        String query,
        ProductStatus status,
        UUID categoryId,
        StockStatusFilter stockStatus,
        Set<UUID> productIds,
        BigDecimal minPrice,
        BigDecimal maxPrice,
        String attributeKey,
        String attributeValue,
        Boolean onSale) {

    public ProductSearchFilter(String query, ProductStatus status, UUID categoryId) {
        this(query, status, categoryId, null, null, null, null, null, null, null);
    }

    public ProductSearchFilter(String query, ProductStatus status, UUID categoryId, StockStatusFilter stockStatus) {
        this(query, status, categoryId, stockStatus, null, null, null, null, null, null);
    }

    public ProductSearchFilter(
            String query,
            ProductStatus status,
            UUID categoryId,
            StockStatusFilter stockStatus,
            Set<UUID> productIds) {
        this(query, status, categoryId, stockStatus, productIds, null, null, null, null, null);
    }

    public static ProductSearchFilter empty() {
        return new ProductSearchFilter(null, null, null, null, null, null, null, null, null, null);
    }

    public ProductSearchFilter withProductIds(Set<UUID> resolvedIds) {
        return new ProductSearchFilter(
                query, status, categoryId, stockStatus, resolvedIds,
                minPrice, maxPrice, attributeKey, attributeValue, onSale);
    }

    public boolean isEmpty() {
        return (query == null || query.isBlank())
                && status == null
                && categoryId == null
                && stockStatus == null
                && productIds == null
                && minPrice == null
                && maxPrice == null
                && (attributeKey == null || attributeKey.isBlank())
                && (attributeValue == null || attributeValue.isBlank())
                && onSale == null;
    }
}
