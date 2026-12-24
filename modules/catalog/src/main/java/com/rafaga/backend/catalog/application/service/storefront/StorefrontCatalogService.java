package com.rafaga.backend.catalog.application.service.storefront;

import com.rafaga.backend.catalog.application.exception.CatalogNotFoundException;
import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.application.port.ProductSearchFilter;
import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.catalog.application.service.CategoryNode;
import com.rafaga.backend.catalog.application.service.CategoryService;
import com.rafaga.backend.catalog.domain.model.Category;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.catalog.domain.model.VariantStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only service that exposes only ACTIVE products and categories as public DTOs.
 * Internal fields such as tenantId, cost, status, and audit timestamps are omitted.
 */
@Service
public class StorefrontCatalogService {

    static final String STOREFRONT_PRODUCT_CACHE_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0";
    static final String STOREFRONT_CATEGORY_SLUG_CACHE_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0";

    private final CatalogStore store;
    private final CategoryService categoryService;
    private final StorefrontProductImageLookup productImageLookup;
    private final StorefrontProductListCache productListCache;

    public StorefrontCatalogService(
            CatalogStore store,
            CategoryService categoryService,
            StorefrontProductImageLookup productImageLookup) {
        this(store, categoryService, productImageLookup, null);
    }

    @Autowired
    public StorefrontCatalogService(
            CatalogStore store,
            CategoryService categoryService,
            StorefrontProductImageLookup productImageLookup,
            StorefrontProductListCache productListCache) {
        this.store = store;
        this.categoryService = categoryService;
        this.productImageLookup = productImageLookup;
        this.productListCache = productListCache;
    }

    @Transactional(readOnly = true)
    public Page<StorefrontProductResponse> listProducts(Pageable pageable) {
        return listProducts(null, null, null, pageable);
    }

    @Transactional(readOnly = true)
    public Page<StorefrontProductResponse> listProducts(
            String query,
            UUID categoryId,
            String categorySlug,
            Pageable pageable) {
        return listProducts(query, categoryId, categorySlug, null, null, null, null, null, pageable);
    }

    @Transactional(readOnly = true)
    public Page<StorefrontProductResponse> listProducts(
            String query,
            UUID categoryId,
            String categorySlug,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            String attributeKey,
            String attributeValue,
            Boolean onSale,
            Pageable pageable) {
        boolean hasAdvancedFilters = minPrice != null
                || maxPrice != null
                || (attributeKey != null && !attributeKey.isBlank())
                || (attributeValue != null && !attributeValue.isBlank())
                || Boolean.TRUE.equals(onSale);
        CachedProductPage cached = (!hasAdvancedFilters && productListCache != null)
                ? productListCache.getOrLoad(
                        query, categoryId, categorySlug, pageable,
                        () -> loadProductPage(query, categoryId, categorySlug, null, null, null, null, null, pageable))
                : loadProductPage(query, categoryId, categorySlug, minPrice, maxPrice, attributeKey, attributeValue, onSale, pageable);
        return new PageImpl<>(cached.content(), pageable, cached.totalElements());
    }

    private CachedProductPage loadProductPage(
            String query,
            UUID categoryId,
            String categorySlug,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            String attributeKey,
            String attributeValue,
            Boolean onSale,
            Pageable pageable) {
        String tenantId = TenantContext.getCurrentTenantId();
        boolean hasQuery = query != null && !query.isBlank();
        boolean hasCategorySlug = categorySlug != null && !categorySlug.isBlank();
        boolean hasAdvancedFilters = minPrice != null
                || maxPrice != null
                || (attributeKey != null && !attributeKey.isBlank())
                || (attributeValue != null && !attributeValue.isBlank())
                || Boolean.TRUE.equals(onSale);
        Page<Product> products;
        if (!hasQuery && categoryId == null && !hasCategorySlug && !hasAdvancedFilters) {
            products = store.findActiveProducts(tenantId, pageable);
        } else {
            UUID effectiveCategoryId = categoryId;
            if (effectiveCategoryId == null && hasCategorySlug) {
                var resolved = store.findCategoryBySlug(categorySlug.trim(), tenantId);
                if (resolved.isEmpty()) {
                    return new CachedProductPage(new ArrayList<>(), 0);
                }
                effectiveCategoryId = resolved.get().getId();
            }
            products = store.searchProducts(
                    tenantId,
                    new ProductSearchFilter(
                            hasQuery ? query.trim() : null,
                            ProductStatus.ACTIVE,
                            effectiveCategoryId,
                            null,
                            null,
                            minPrice,
                            maxPrice,
                            attributeKey,
                            attributeValue,
                            onSale),
                    pageable);
        }
        Map<UUID, List<StorefrontProductImageLookup.Image>> imagesByProduct =
                productImageLookup.findByProductIds(products.getContent().stream()
                        .map(Product::getId)
                        .toList());
        List<StorefrontProductResponse> items = products.getContent().stream()
                .map(product -> toStorefrontProduct(
                        product, imagesByProduct.getOrDefault(product.getId(), List.of())))
                .collect(Collectors.toCollection(ArrayList::new));
        return new CachedProductPage(items, products.getTotalElements());
    }

    private static final int DEFAULT_FEATURED_LIMIT = 6;
    private static final int MAX_FEATURED_LIMIT = 20;

    @Transactional(readOnly = true)
    public List<StorefrontProductResponse> listFeaturedProducts(int limit) {
        int effectiveLimit = limit <= 0
                ? DEFAULT_FEATURED_LIMIT
                : Math.min(limit, MAX_FEATURED_LIMIT);
        String tenantId = TenantContext.getCurrentTenantId();
        List<Product> products = store.findFeaturedActiveProducts(tenantId, effectiveLimit);
        if (products.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<StorefrontProductImageLookup.Image>> imagesByProduct =
                productImageLookup.findByProductIds(products.stream()
                        .map(Product::getId)
                        .toList());
        return products.stream()
                .map(product -> toStorefrontProduct(
                        product, imagesByProduct.getOrDefault(product.getId(), List.of())))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    @Transactional(readOnly = true)
    public StorefrontProductResponse getProductBySlug(String slug) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = store.findActiveProductBySlug(slug, tenantId)
                .orElseThrow(() -> new CatalogNotFoundException("Product", slug));
        List<StorefrontProductImageLookup.Image> images = productImageLookup
                .findByProductIds(List.of(product.getId()))
                .getOrDefault(product.getId(), List.of());
        return toStorefrontProduct(product, images);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "storefront-products", key = STOREFRONT_PRODUCT_CACHE_KEY, sync = true)
    public StorefrontProductResponse getProductById(UUID productId) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = store.findActiveProduct(productId, tenantId)
                .orElseThrow(() -> new CatalogNotFoundException("Product", productId));
        List<StorefrontProductImageLookup.Image> images = productImageLookup
                .findByProductIds(List.of(productId))
                .getOrDefault(productId, List.of());
        return toStorefrontProduct(product, images);
    }

    public List<StorefrontCategoryResponse> getCategoryTree() {
        return categoryService.getCategoryTree().stream()
                .map(this::toStorefrontCategory)
                .toList();
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "storefront-categories", key = STOREFRONT_CATEGORY_SLUG_CACHE_KEY, sync = true)
    public StorefrontCategoryResponse getCategoryBySlug(String slug) {
        String tenantId = TenantContext.getCurrentTenantId();
        Category category = store.findCategoryBySlug(slug, tenantId)
                .orElseThrow(() -> new CatalogNotFoundException("Category", slug));
        return findNodeById(categoryService.getCategoryTree(), category.getId())
                .map(this::toStorefrontCategory)
                .orElseGet(() -> toStorefrontCategoryFromEntity(category));
    }

    private static java.util.Optional<CategoryNode> findNodeById(List<CategoryNode> nodes, UUID targetId) {
        if (nodes == null || nodes.isEmpty()) {
            return java.util.Optional.empty();
        }
        for (CategoryNode node : nodes) {
            if (targetId.equals(node.id())) {
                return java.util.Optional.of(node);
            }
            java.util.Optional<CategoryNode> nested = findNodeById(node.children(), targetId);
            if (nested.isPresent()) {
                return nested;
            }
        }
        return java.util.Optional.empty();
    }

    // -------------------------------------------------------------------------
    // Mappings
    // -------------------------------------------------------------------------

    private StorefrontProductResponse toStorefrontProduct(
            Product product, List<StorefrontProductImageLookup.Image> images) {
        return new StorefrontProductResponse(
                product.getId(),
                product.getSku(),
                product.getName(),
                product.getSlug(),
                product.getDescription(),
                product.getBasePrice(),
                product.getCompareAtPrice(),
                product.isAvailable(),
                product.getCategories().stream()
                        .map(cat -> new StorefrontProductResponse.CategorySummary(
                                cat.getName(), cat.getSlug()))
                        .collect(Collectors.toCollection(ArrayList::new)),
                product.getVariants().stream()
                        .map(variant -> new StorefrontProductResponse.VariantSummary(
                                variant.getId(),
                                variant.getSku(),
                                variant.getName(),
                                variant.getAttributes(),
                                product.getBasePrice().add(variant.getPriceAdjustment()),
                                variant.getStatus() == VariantStatus.ACTIVE))
                        .collect(Collectors.toCollection(ArrayList::new)),
                images.stream()
                        .map(image -> new StorefrontProductResponse.ImageSummary(
                                image.url(), image.contentType(), image.width(), image.height(),
                                image.position(), image.primary()))
                        .collect(Collectors.toCollection(ArrayList::new)),
                product.getPriceTiers().stream()
                        .sorted(Comparator.comparingInt(tier -> tier.getMinQuantity()))
                        .map(tier -> new StorefrontProductResponse.PriceTierSummary(
                                tier.getTierCode(),
                                tier.getLabel(),
                                tier.getMinQuantity(),
                                tier.getUnitPrice(),
                                tier.getDiscountPercent()))
                        .collect(Collectors.toCollection(ArrayList::new)),
                product.isFeatured());
    }

    private StorefrontCategoryResponse toStorefrontCategory(CategoryNode node) {
        return new StorefrontCategoryResponse(
                node.id(),
                node.name(),
                node.slug(),
                node.children().stream()
                        .map(this::toStorefrontCategory)
                        .toList());
    }

    private StorefrontCategoryResponse toStorefrontCategoryFromEntity(Category category) {
        return new StorefrontCategoryResponse(
                category.getId(),
                category.getName(),
                category.getSlug(),
                new ArrayList<>());
    }
}
