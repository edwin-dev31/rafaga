package com.rafaga.backend.catalog.domain.model;

import com.rafaga.backend.common.application.tenant.CurrentTenantIdSupplier;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.text.Normalizer;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.FilterDef;
import org.hibernate.annotations.ParamDef;

@Entity
@FilterDef(name = "catalogTenant", parameters = @ParamDef(
        name = "tenantId", type = String.class, resolver = CurrentTenantIdSupplier.class),
        autoEnabled = true, applyToLoadByKey = true)
@Filter(name = "catalogTenant", condition = "tenant_id = :tenantId")
@Table(
        name = "products",
        indexes = @Index(name = "idx_products_tenant_id", columnList = "tenant_id"),
        uniqueConstraints = @UniqueConstraint(
                name = "uk_products_tenant_sku", columnNames = {"tenant_id", "sku"}))
public class Product {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 36, updatable = false)
    private String tenantId;

    @Column(nullable = false, length = 100)
    private String sku;

    @Column(nullable = false, length = 200)
    private String name;

    @Column(length = 220)
    private String slug;

    @Column(length = 5000)
    private String description;

    @Column(name = "base_price", nullable = false, precision = 19, scale = 2)
    private BigDecimal basePrice;

    @Column(name = "compare_at_price", precision = 19, scale = 2)
    private BigDecimal compareAtPrice;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ProductStatus status;

    @Column(nullable = false)
    private boolean featured;

    @Column(name = "featured_order")
    private Integer featuredOrder;

    @ManyToMany(fetch = FetchType.LAZY)
    @BatchSize(size = 50)
    @JoinTable(
            name = "product_categories",
            joinColumns = @JoinColumn(name = "product_id"),
            inverseJoinColumns = @JoinColumn(name = "category_id"))
    private Set<Category> categories = new LinkedHashSet<>();

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 50)
    private List<ProductVariant> variants = new ArrayList<>();

    @OneToMany(mappedBy = "product", cascade = CascadeType.ALL, orphanRemoval = true)
    @BatchSize(size = 50)
    private List<ProductPriceTier> priceTiers = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected Product() {
    }

    public Product(String tenantId, String sku, String name, String description,
            BigDecimal basePrice, Instant now) {
        this.tenantId = Objects.requireNonNull(tenantId, "tenantId must not be null");
        this.sku = Objects.requireNonNull(sku, "sku must not be null");
        this.createdAt = Objects.requireNonNull(now, "now must not be null");
        this.status = ProductStatus.DRAFT;
        this.slug = slugify(name, sku);
        update(name, description, basePrice, status, now);
    }

    public static String slugify(String raw, String fallback) {
        String source = (raw == null || raw.isBlank()) ? fallback : raw;
        String normalized = Normalizer.normalize(source, Normalizer.Form.NFD)
                .replaceAll("\\p{InCombiningDiacriticalMarks}+", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-");
        int start = 0;
        int end = normalized.length();
        while (start < end && normalized.charAt(start) == '-') {
            start++;
        }
        while (end > start && normalized.charAt(end - 1) == '-') {
            end--;
        }
        normalized = normalized.substring(start, end);
        if (normalized.isEmpty()) {
            return Objects.requireNonNull(fallback, "fallback must not be null").toLowerCase(Locale.ROOT);
        }
        return normalized.length() > 200 ? normalized.substring(0, 200) : normalized;
    }

    public void setSlug(String slug) {
        this.slug = slugify(slug, this.sku);
    }

    public void setCompareAtPrice(BigDecimal compareAtPrice) {
        if (compareAtPrice != null && compareAtPrice.signum() < 0) {
            throw new IllegalArgumentException("compareAtPrice must not be negative");
        }
        this.compareAtPrice = compareAtPrice;
    }

    public void setFeaturedOrder(Integer featuredOrder) {
        if (featuredOrder != null && featuredOrder < 0) {
            throw new IllegalArgumentException("featuredOrder must not be negative");
        }
        this.featuredOrder = featuredOrder;
    }

    public void replacePriceTiers(List<ProductPriceTier> replacements) {
        Objects.requireNonNull(replacements, "replacements must not be null");
        java.util.Map<String, ProductPriceTier> incomingByCode = new java.util.LinkedHashMap<>();
        for (ProductPriceTier tier : replacements) {
            if (tier.getProduct() != this) {
                throw new IllegalArgumentException("Price tier belongs to another product");
            }
            if (incomingByCode.put(tier.getTierCode(), tier) != null) {
                throw new IllegalArgumentException("Duplicate price tier code: " + tier.getTierCode());
            }
        }
        java.util.Map<String, ProductPriceTier> existingByCode = new java.util.LinkedHashMap<>();
        for (ProductPriceTier existing : priceTiers) {
            existingByCode.put(existing.getTierCode(), existing);
        }
        priceTiers.removeIf(existing -> !incomingByCode.containsKey(existing.getTierCode()));
        for (ProductPriceTier incoming : incomingByCode.values()) {
            ProductPriceTier existing = existingByCode.get(incoming.getTierCode());
            if (existing != null) {
                existing.update(
                        incoming.getLabel(),
                        incoming.getMinQuantity(),
                        incoming.getUnitPrice(),
                        incoming.getDiscountPercent());
            } else {
                priceTiers.add(incoming);
            }
        }
    }

    /** Resolves the effective unit price for a given quantity using the highest matching price tier. */
    public BigDecimal resolveUnitPriceForQuantity(BigDecimal baseUnitPrice, int quantity) {
        return priceTiers.stream()
                .filter(tier -> quantity >= tier.getMinQuantity())
                .max(Comparator.comparingInt(ProductPriceTier::getMinQuantity))
                .map(tier -> tier.resolveUnitPrice(baseUnitPrice))
                .orElse(baseUnitPrice);
    }

    public boolean isAvailable() {
        return status == ProductStatus.ACTIVE
                && (variants.isEmpty()
                        || variants.stream().anyMatch(v -> v.getStatus() == VariantStatus.ACTIVE));
    }

    public void update(String name, String description, BigDecimal basePrice,
            ProductStatus status, Instant now) {
        update(name, description, basePrice, status, null, now);
    }

    public void update(String name, String description, BigDecimal basePrice,
            ProductStatus status, Boolean featured, Instant now) {
        Objects.requireNonNull(basePrice, "basePrice must not be null");
        if (basePrice.signum() < 0) {
            throw new IllegalArgumentException("basePrice must not be negative");
        }
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.description = description;
        this.basePrice = basePrice;
        this.status = Objects.requireNonNull(status, "status must not be null");
        if (featured != null) {
            this.featured = featured;
        }
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void setFeatured(boolean featured, Instant now) {
        this.featured = featured;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void addCategory(Category category) {
        Objects.requireNonNull(category, "category must not be null");
        if (!tenantId.equals(category.getTenantId())) {
            throw new IllegalArgumentException("Category belongs to another tenant");
        }
        categories.add(category);
    }

    public void replaceCategories(Set<Category> replacements) {
        Objects.requireNonNull(replacements, "replacements must not be null");
        for (Category category : replacements) {
            if (!tenantId.equals(category.getTenantId())) {
                throw new IllegalArgumentException("Category belongs to another tenant");
            }
        }
        categories.clear();
        categories.addAll(replacements);
    }

    public void addVariant(ProductVariant variant) {
        Objects.requireNonNull(variant, "variant must not be null");
        if (variant.getProduct() != this) {
            throw new IllegalArgumentException("Variant belongs to another product");
        }
        variants.add(variant);
    }

    public UUID getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getSlug() { return slug; }
    public String getDescription() { return description; }
    public BigDecimal getBasePrice() { return basePrice; }
    public BigDecimal getCompareAtPrice() { return compareAtPrice; }
    public ProductStatus getStatus() { return status; }
    public boolean isFeatured() { return featured; }
    public Integer getFeaturedOrder() { return featuredOrder; }
    public Set<Category> getCategories() { return Collections.unmodifiableSet(categories); }
    public List<ProductVariant> getVariants() { return Collections.unmodifiableList(variants); }
    public List<ProductPriceTier> getPriceTiers() { return Collections.unmodifiableList(priceTiers); }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
