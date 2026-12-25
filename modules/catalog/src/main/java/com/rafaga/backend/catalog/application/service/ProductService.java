package com.rafaga.backend.catalog.application.service;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.command.UpdateProduct;
import com.rafaga.backend.catalog.application.exception.CatalogConflictException;
import com.rafaga.backend.catalog.application.exception.CatalogNotFoundException;
import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.application.port.ProductSearchFilter;
import com.rafaga.backend.catalog.application.port.ProductStockStatusLookup;
import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.catalog.domain.event.ProductCreatedEvent;
import com.rafaga.backend.catalog.domain.event.ProductDeletedEvent;
import com.rafaga.backend.catalog.domain.event.ProductUpdatedEvent;
import com.rafaga.backend.catalog.domain.model.Category;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductPriceTier;
import com.rafaga.backend.catalog.domain.model.ProductVariant;
import com.rafaga.backend.catalog.domain.model.VariantStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService implements CatalogProductAccess {
    static final String PRODUCT_CACHE_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId() + ':' + #p0";

    private final CatalogStore store;
    private final ApplicationEventPublisher events;
    private final TenantLimitsQuery limitsQuery;
    private final ObjectProvider<StorefrontProductImageLookup> imageLookupProvider;
    private final ObjectProvider<ProductStockStatusLookup> stockStatusLookupProvider;
    private final Clock clock;

    public ProductService(CatalogStore store, ApplicationEventPublisher events) {
        this(store, events, null, null, null, Clock.systemUTC());
    }

    ProductService(CatalogStore store, ApplicationEventPublisher events, Clock clock) {
        this(store, events, null, null, null, clock);
    }

    @Autowired
    public ProductService(
            CatalogStore store,
            ApplicationEventPublisher events,
            ObjectProvider<TenantLimitsQuery> limitsQueryProvider,
            ObjectProvider<StorefrontProductImageLookup> imageLookupProvider,
            ObjectProvider<ProductStockStatusLookup> stockStatusLookupProvider) {
        this(
                store,
                events,
                limitsQueryProvider.getIfAvailable(),
                imageLookupProvider,
                stockStatusLookupProvider,
                Clock.systemUTC());
    }

    ProductService(CatalogStore store, ApplicationEventPublisher events, TenantLimitsQuery limitsQuery, Clock clock) {
        this(store, events, limitsQuery, null, null, clock);
    }

    ProductService(
            CatalogStore store,
            ApplicationEventPublisher events,
            TenantLimitsQuery limitsQuery,
            ObjectProvider<StorefrontProductImageLookup> imageLookupProvider,
            ObjectProvider<ProductStockStatusLookup> stockStatusLookupProvider,
            Clock clock) {
        this.store = store;
        this.events = events;
        this.limitsQuery = limitsQuery;
        this.imageLookupProvider = imageLookupProvider;
        this.stockStatusLookupProvider = stockStatusLookupProvider;
        this.clock = clock;
    }

    @Transactional
    @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    public ProductView createProduct(CreateProduct command) {
        String tenantId = TenantContext.getCurrentTenantId();
        if (store.findProductBySku(command.sku(), tenantId).isPresent()) {
            throw new CatalogConflictException("Product SKU already exists for tenant");
        }
        if (limitsQuery != null) {
            limitsQuery.findLimits(tenantId).ifPresent(limits -> {
                long currentProducts = store.countProducts(tenantId);
                if (currentProducts >= limits.maxProducts()) {
                    throw new TenantLimitExceededException("products", limits.maxProducts(), currentProducts);
                }
            });
        }
        Product product = new Product(tenantId, command.sku(), command.name(),
                command.description(), command.basePrice(), clock.instant());
        if (command.slug() != null && !command.slug().isBlank()) {
            product.setSlug(command.slug());
            ensureUniqueSlug(product.getSlug(), tenantId, null);
        } else if (store.findProductBySlug(product.getSlug(), tenantId).isPresent()) {
            product.setSlug(product.getSlug() + "-" + command.sku());
            ensureUniqueSlug(product.getSlug(), tenantId, null);
        }
        if (command.compareAtPrice() != null) {
            product.setCompareAtPrice(command.compareAtPrice());
        }
        if (command.featuredOrder() != null) {
            product.setFeaturedOrder(command.featuredOrder());
        }
        if (command.featured()) {
            product.setFeatured(true, clock.instant());
        }
        for (Category category : categories(command.categoryIds(), tenantId)) {
            product.addCategory(category);
        }
        for (CreateProduct.Variant variant : command.variants()) {
            product.addVariant(new ProductVariant(product, variant.sku(), variant.name(),
                    variant.attributes(), variant.priceAdjustment()));
        }
        if (!command.priceTiers().isEmpty()) {
            product.replacePriceTiers(toPriceTierEntities(product, command.priceTiers()));
        }
        Product saved = store.saveProduct(product);
        events.publishEvent(new ProductCreatedEvent(saved.getId(), tenantId, saved.getSku()));
        return ProductView.from(saved);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductView updateProduct(UUID productId, UpdateProduct command) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = product(productId, tenantId);
        product.update(command.name(), command.description(), command.basePrice(),
                command.status(), command.featured(), clock.instant());
        if (command.slug() != null && !command.slug().isBlank()) {
            String candidateSlug = Product.slugify(command.slug(), product.getSku());
            ensureUniqueSlug(candidateSlug, tenantId, productId);
            product.setSlug(candidateSlug);
        }
        if (command.compareAtPrice() != null) {
            product.setCompareAtPrice(command.compareAtPrice());
        }
        if (command.featuredOrder() != null) {
            product.setFeaturedOrder(command.featuredOrder());
        }
        if (command.priceTiers() != null) {
            product.replacePriceTiers(toPriceTierEntities(product, command.priceTiers()));
        }
        if (command.categoryIds() != null) {
            product.replaceCategories(categories(command.categoryIds(), tenantId));
        }
        Product saved = store.saveProduct(product);
        Map<String, Object> changes = new LinkedHashMap<>();
        changes.put("name", saved.getName());
        changes.put("description", saved.getDescription());
        changes.put("basePrice", saved.getBasePrice());
        changes.put("status", saved.getStatus());
        if (command.featured() != null) {
            changes.put("featured", saved.isFeatured());
        }
        if (command.categoryIds() != null) {
            changes.put("categoryIds", command.categoryIds());
        }
        events.publishEvent(new ProductUpdatedEvent(productId, tenantId, changes));
        return ProductView.from(saved);
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "products", key = PRODUCT_CACHE_KEY)
    public ProductView getProductById(UUID productId) {
        Product product = product(productId, TenantContext.getCurrentTenantId());
        return ProductView.from(product, resolvePrimaryImageUrl(product.getId()));
    }

    /**
     * Reads the current product state directly from the database without populating
     * the {@code products} cache (used by async post-creation listeners so they do
     * not race with immediate status updates and cache stale DRAFT snapshots).
     */
    @Transactional(readOnly = true)
    public ProductView getProductByIdUncached(UUID productId) {
        return ProductView.from(product(productId, TenantContext.getCurrentTenantId()));
    }

    @Transactional(readOnly = true)
    public Page<ProductView> searchProducts(Pageable pageable) {
        return searchProducts(ProductSearchFilter.empty(), pageable);
    }

    @Transactional(readOnly = true)
    public Page<ProductView> searchProducts(ProductSearchFilter filter, Pageable pageable) {
        String tenantId = TenantContext.getCurrentTenantId();
        Page<Product> page;
        if (filter == null || filter.isEmpty()) {
            page = store.searchProducts(tenantId, pageable);
        } else {
            ProductSearchFilter effectiveFilter = filter;
            ProductStockStatusLookup stockStatusLookup =
                    stockStatusLookupProvider == null ? null : stockStatusLookupProvider.getIfAvailable();
            if (filter.stockStatus() != null && stockStatusLookup != null) {
                Set<UUID> matchingIds = stockStatusLookup.findProductIdsByStockStatus(tenantId, filter.stockStatus());
                effectiveFilter = filter.withProductIds(matchingIds);
            }
            page = store.searchProducts(tenantId, effectiveFilter, pageable);
        }
        Map<UUID, String> primaryImages = resolvePrimaryImageUrls(
                page.getContent().stream().map(Product::getId).toList());
        return page.map(p -> ProductView.from(p, primaryImages.get(p.getId())));
    }

    private String resolvePrimaryImageUrl(UUID productId) {
        if (imageLookupProvider == null || productId == null) {
            return null;
        }
        return resolvePrimaryImageUrls(java.util.List.of(productId)).get(productId);
    }

    private Map<UUID, String> resolvePrimaryImageUrls(java.util.List<UUID> productIds) {
        StorefrontProductImageLookup imageLookup =
                imageLookupProvider == null ? null : imageLookupProvider.getIfAvailable();
        if (imageLookup == null || productIds == null || productIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, java.util.List<StorefrontProductImageLookup.Image>> imagesByProduct =
                imageLookup.findByProductIds(productIds);
        if (imagesByProduct == null || imagesByProduct.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> result = new LinkedHashMap<>();
        for (Map.Entry<UUID, java.util.List<StorefrontProductImageLookup.Image>> entry : imagesByProduct.entrySet()) {
            java.util.List<StorefrontProductImageLookup.Image> imgs = entry.getValue();
            if (imgs == null || imgs.isEmpty()) {
                continue;
            }
            String url = imgs.stream()
                    .filter(StorefrontProductImageLookup.Image::primary)
                    .findFirst()
                    .orElse(imgs.get(0))
                    .url();
            if (url != null) {
                result.put(entry.getKey(), url);
            }
        }
        return result;
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductView setFeatured(UUID productId, boolean featured) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = product(productId, tenantId);
        product.setFeatured(featured, clock.instant());
        Product saved = store.saveProduct(product);
        events.publishEvent(new ProductUpdatedEvent(productId, tenantId, Map.of("featured", saved.isFeatured())));
        return ProductView.from(saved, resolvePrimaryImageUrl(saved.getId()));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public void deleteProduct(UUID productId) {
        String tenantId = TenantContext.getCurrentTenantId();
        store.deleteProduct(product(productId, tenantId));
        events.publishEvent(new ProductDeletedEvent(productId, tenantId));
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductView addVariant(UUID productId, CreateProduct.Variant command) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = product(productId, tenantId);
        product.addVariant(new ProductVariant(
                product, command.sku(), command.name(), command.attributes(), command.priceAdjustment()));
        Product saved = store.saveProduct(product);
        events.publishEvent(new ProductUpdatedEvent(productId, tenantId, Map.of("variantAdded", command.sku())));
        return ProductView.from(saved);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductView updateVariant(
            UUID productId,
            UUID variantId,
            String sku,
            String name,
            Map<String, String> attributes,
            java.math.BigDecimal priceAdjustment,
            VariantStatus status) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = product(productId, tenantId);
        ProductVariant variant = product.getVariants().stream()
                .filter(candidate -> variantId.equals(candidate.getId()))
                .findFirst()
                .orElseThrow(() -> new CatalogNotFoundException("Product variant", variantId));
        variant.update(sku, name, attributes, priceAdjustment, status);
        Product saved = store.saveProduct(product);
        events.publishEvent(new ProductUpdatedEvent(productId, tenantId, Map.of("variantUpdated", variantId.toString())));
        return ProductView.from(saved);
    }

    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = {"products", "storefront-products"}, key = PRODUCT_CACHE_KEY),
            @CacheEvict(cacheNames = "storefront-product-lists", allEntries = true)
    })
    public ProductView archiveVariant(UUID productId, UUID variantId) {
        String tenantId = TenantContext.getCurrentTenantId();
        Product product = product(productId, tenantId);
        ProductVariant variant = product.getVariants().stream()
                .filter(candidate -> variantId.equals(candidate.getId()))
                .findFirst()
                .orElseThrow(() -> new CatalogNotFoundException("Product variant", variantId));
        variant.archive();
        Product saved = store.saveProduct(product);
        events.publishEvent(new ProductUpdatedEvent(productId, tenantId, Map.of("variantArchived", variantId.toString())));
        return ProductView.from(saved);
    }

    private void ensureUniqueSlug(String slug, String tenantId, UUID currentProductId) {
        store.findProductBySlug(slug, tenantId)
                .filter(existing -> currentProductId == null || !currentProductId.equals(existing.getId()))
                .ifPresent(existing -> {
                    throw new CatalogConflictException("Product slug already exists for tenant");
                });
    }

    private static java.util.List<ProductPriceTier> toPriceTierEntities(
            Product product, java.util.List<CreateProduct.PriceTier> tiers) {
        return tiers.stream()
                .map(tier -> new ProductPriceTier(
                        product,
                        tier.tierCode(),
                        tier.label(),
                        tier.minQuantity(),
                        tier.unitPrice(),
                        tier.discountPercent()))
                .toList();
    }

    private Product product(UUID id, String tenantId) {
        return store.findProduct(id, tenantId)
                .orElseThrow(() -> new CatalogNotFoundException("Product", id));
    }

    private Set<Category> categories(Set<UUID> categoryIds, String tenantId) {
        Set<Category> result = new LinkedHashSet<>();
        for (UUID id : categoryIds) {
            result.add(store.findCategory(id, tenantId)
                    .orElseThrow(() -> new CatalogNotFoundException("Category", id)));
        }
        return result;
    }

    @Override
    @Transactional(readOnly = true)
    public boolean productExists(UUID productId, String tenantId) {
        return store.findProduct(productId, tenantId).isPresent();
    }

    @Override
    @Transactional(readOnly = true)
    public boolean activeProductExists(UUID productId, String tenantId) {
        return store.findActiveProduct(productId, tenantId).isPresent();
    }

    @Transactional(readOnly = true)
    public long countProducts() {
        return store.countProducts(TenantContext.getCurrentTenantId());
    }

    @Transactional(readOnly = true)
    public boolean existsBySku(String sku) {
        if (sku == null || sku.isBlank()) {
            return false;
        }
        return store.findProductBySku(sku.trim(), TenantContext.getCurrentTenantId()).isPresent();
    }
}
