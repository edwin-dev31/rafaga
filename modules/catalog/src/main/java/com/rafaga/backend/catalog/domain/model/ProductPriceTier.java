package com.rafaga.backend.catalog.domain.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import org.hibernate.annotations.Filter;

/**
 * Extensible pricing tier attached to a product (e.g. retail, wholesale, distributor, VIP).
 * Supports either an explicit unit price or a percentage discount over the base unit price.
 */
@Entity
@Filter(name = "catalogTenant", condition = "tenant_id = :tenantId")
@Table(
        name = "product_price_tiers",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_product_price_tiers_code", columnNames = {"product_id", "tier_code"}))
public class ProductPriceTier {
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 36, updatable = false)
    private String tenantId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, updatable = false)
    private Product product;

    @Column(name = "tier_code", nullable = false, length = 50)
    private String tierCode;

    @Column(nullable = false, length = 120)
    private String label;

    @Column(name = "min_quantity", nullable = false)
    private int minQuantity;

    @Column(name = "unit_price", precision = 19, scale = 2)
    private BigDecimal unitPrice;

    @Column(name = "discount_percent", precision = 5, scale = 2)
    private BigDecimal discountPercent;

    protected ProductPriceTier() {
    }

    public ProductPriceTier(
            Product product,
            String tierCode,
            String label,
            int minQuantity,
            BigDecimal unitPrice,
            BigDecimal discountPercent) {
        this.product = Objects.requireNonNull(product, "product must not be null");
        this.tenantId = product.getTenantId();
        String normalizedCode = Objects.requireNonNull(tierCode, "tierCode must not be null").trim().toUpperCase(Locale.ROOT);
        if (normalizedCode.isEmpty()) {
            throw new IllegalArgumentException("tierCode must not be blank");
        }
        String normalizedLabel = Objects.requireNonNull(label, "label must not be null").trim();
        if (normalizedLabel.isEmpty()) {
            throw new IllegalArgumentException("label must not be blank");
        }
        this.tierCode = normalizedCode;
        applyPricing(normalizedLabel, minQuantity, unitPrice, discountPercent);
    }

    /** Updates mutable pricing fields in place so JPA updates the existing row instead of delete+insert. */
    public void update(String label, int minQuantity, BigDecimal unitPrice, BigDecimal discountPercent) {
        String normalizedLabel = Objects.requireNonNull(label, "label must not be null").trim();
        if (normalizedLabel.isEmpty()) {
            throw new IllegalArgumentException("label must not be blank");
        }
        applyPricing(normalizedLabel, minQuantity, unitPrice, discountPercent);
    }

    private void applyPricing(
            String normalizedLabel, int minQuantity, BigDecimal unitPrice, BigDecimal discountPercent) {
        if (minQuantity < 1) {
            throw new IllegalArgumentException("minQuantity must be at least 1");
        }
        if (unitPrice == null && discountPercent == null) {
            throw new IllegalArgumentException("Either unitPrice or discountPercent must be provided");
        }
        if (unitPrice != null && unitPrice.signum() < 0) {
            throw new IllegalArgumentException("unitPrice must not be negative");
        }
        if (discountPercent != null
                && (discountPercent.compareTo(BigDecimal.ZERO) <= 0
                        || discountPercent.compareTo(ONE_HUNDRED) > 0)) {
            throw new IllegalArgumentException("discountPercent must be in (0, 100]");
        }
        this.label = normalizedLabel;
        this.minQuantity = minQuantity;
        this.unitPrice = unitPrice;
        this.discountPercent = discountPercent;
    }

    /** Computes the effective unit price for this tier given a base unit price. */
    public BigDecimal resolveUnitPrice(BigDecimal baseUnitPrice) {
        Objects.requireNonNull(baseUnitPrice, "baseUnitPrice must not be null");
        if (unitPrice != null) {
            return unitPrice;
        }
        BigDecimal factor = BigDecimal.ONE.subtract(discountPercent.divide(ONE_HUNDRED, 6, RoundingMode.HALF_UP));
        return baseUnitPrice.multiply(factor).setScale(2, RoundingMode.HALF_UP);
    }

    public UUID getId() { return id; }
    public String getTenantId() { return tenantId; }
    public Product getProduct() { return product; }
    public String getTierCode() { return tierCode; }
    public String getLabel() { return label; }
    public int getMinQuantity() { return minQuantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getDiscountPercent() { return discountPercent; }
}
