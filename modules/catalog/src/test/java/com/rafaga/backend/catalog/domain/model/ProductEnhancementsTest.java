package com.rafaga.backend.catalog.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ProductEnhancementsTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    void slugifiesAccentsSymbolsAndFallsBackToSku() {
        assertThat(Product.slugify("Pantalón Pinzas Wide-Leg!", "SKU-1"))
                .isEqualTo("pantalon-pinzas-wide-leg");
        assertThat(Product.slugify("   !!!   ", "SKU-99")).isEqualTo("sku-99");
        assertThat(Product.slugify(null, "SKU-2")).isEqualTo("sku-2");
    }

    @Test
    void resolvesMultiTierPricingByQuantityAndValidatesTierConstraints() {
        Product product = new Product("tenant-1", "BLZ-1", "Blazer Marfil", "Lino", new BigDecimal("200000"), NOW);
        ProductPriceTier tier6 = new ProductPriceTier(
                product, "wholesale_6", "Mayorista 6+", 6, null, new BigDecimal("25"));
        ProductPriceTier tier12 = new ProductPriceTier(
                product, "distributor_12", "Distribuidor 12+", 12, new BigDecimal("130000.00"), null);

        product.replacePriceTiers(List.of(tier6, tier12));

        assertThat(product.resolveUnitPriceForQuantity(new BigDecimal("200000"), 1))
                .isEqualByComparingTo("200000");
        assertThat(product.resolveUnitPriceForQuantity(new BigDecimal("200000"), 6))
                .isEqualByComparingTo("150000.00");
        assertThat(product.resolveUnitPriceForQuantity(new BigDecimal("200000"), 12))
                .isEqualByComparingTo("130000.00");
        assertThat(tier6.getTierCode()).isEqualTo("WHOLESALE_6");

        assertThatThrownBy(() -> new ProductPriceTier(product, " ", "Bad", 1, BigDecimal.TEN, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductPriceTier(product, "A", " ", 1, BigDecimal.TEN, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductPriceTier(product, "A", "Label", 0, BigDecimal.TEN, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductPriceTier(product, "A", "Label", 1, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductPriceTier(product, "A", "Label", 1, new BigDecimal("-1"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ProductPriceTier(product, "A", "Label", 1, null, new BigDecimal("101")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void validatesCompareAtPriceFeaturedOrderAndAvailability() {
        Product product = new Product("tenant-1", "BLZ-2", "Blazer", null, new BigDecimal("200000"), NOW);
        assertThat(product.isAvailable()).isFalse();

        product.update("Blazer", null, new BigDecimal("200000"), ProductStatus.ACTIVE, true, NOW);
        product.setCompareAtPrice(new BigDecimal("250000"));
        product.setFeaturedOrder(1);
        product.setSlug("blazer-lino");

        assertThat(product.getCompareAtPrice()).isEqualByComparingTo("250000");
        assertThat(product.getFeaturedOrder()).isEqualTo(1);
        assertThat(product.getSlug()).isEqualTo("blazer-lino");
        assertThat(product.isAvailable()).isTrue();

        ProductVariant variant = new ProductVariant(product, "BLZ-2-M", "Talla M", Map.of("talla", "M"), BigDecimal.ZERO);
        product.addVariant(variant);
        assertThat(product.isAvailable()).isTrue();
        variant.archive();
        assertThat(product.isAvailable()).isFalse();

        assertThatThrownBy(() -> product.setCompareAtPrice(new BigDecimal("-5")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> product.setFeaturedOrder(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void replacesPriceTiersInPlaceWhenTierCodesMatch() {
        Product product = new Product("tenant-1", "BLZ-3", "Blazer", null, new BigDecimal("200000"), NOW);
        ProductPriceTier initialWholesale = new ProductPriceTier(
                product, "WHOLESALE_6", "Mayorista 6+", 6, null, new BigDecimal("25"));
        ProductPriceTier initialVip = new ProductPriceTier(
                product, "VIP_12", "VIP 12+", 12, new BigDecimal("130000.00"), null);
        product.replacePriceTiers(List.of(initialWholesale, initialVip));

        ProductPriceTier updatedWholesale = new ProductPriceTier(
                product, "WHOLESALE_6", "Mayorista Actualizado", 8, null, new BigDecimal("30"));
        ProductPriceTier newDistributor = new ProductPriceTier(
                product, "DIST_20", "Distribuidor 20+", 20, new BigDecimal("110000.00"), null);
        product.replacePriceTiers(List.of(updatedWholesale, newDistributor));

        assertThat(product.getPriceTiers()).hasSize(2);
        assertThat(product.getPriceTiers().get(0)).isSameAs(initialWholesale);
        assertThat(initialWholesale.getLabel()).isEqualTo("Mayorista Actualizado");
        assertThat(initialWholesale.getMinQuantity()).isEqualTo(8);
        assertThat(initialWholesale.getDiscountPercent()).isEqualByComparingTo("30");
        assertThat(product.getPriceTiers().get(1).getTierCode()).isEqualTo("DIST_20");

        // Switch existing tier from percentage discount to fixed unit price
        ProductPriceTier fixedWholesale = new ProductPriceTier(
                product, "WHOLESALE_6", "Mayorista Fijo", 6, new BigDecimal("125000.00"), null);
        product.replacePriceTiers(List.of(fixedWholesale));
        assertThat(product.getPriceTiers()).hasSize(1);
        assertThat(product.getPriceTiers().get(0)).isSameAs(initialWholesale);
        assertThat(initialWholesale.getUnitPrice()).isEqualByComparingTo("125000.00");
        assertThat(initialWholesale.getDiscountPercent()).isNull();
        assertThat(product.resolveUnitPriceForQuantity(new BigDecimal("200000"), 6))
                .isEqualByComparingTo("125000.00");

        // Reject invalid in-place updates on ProductPriceTier
        assertThatThrownBy(() -> initialWholesale.update("   ", 6, BigDecimal.TEN, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> initialWholesale.update("Valido", 0, BigDecimal.TEN, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> initialWholesale.update("Valido", 6, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> initialWholesale.update("Valido", 6, new BigDecimal("-1"), null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> initialWholesale.update("Valido", 6, null, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);

        // Reject tier belonging to another product
        Product otherProduct = new Product("tenant-1", "BLZ-9", "Otro", null, new BigDecimal("100000"), NOW);
        ProductPriceTier foreignTier = new ProductPriceTier(
                otherProduct, "WHOLESALE_6", "Ajeno", 6, null, new BigDecimal("20"));
        assertThatThrownBy(() -> product.replacePriceTiers(List.of(foreignTier)))
                .isInstanceOf(IllegalArgumentException.class);

        // Reject duplicate tier codes (case-insensitive)
        ProductPriceTier duplicateA = new ProductPriceTier(
                product, "WHOLESALE_6", "A", 6, null, new BigDecimal("25"));
        ProductPriceTier duplicateB = new ProductPriceTier(
                product, "wholesale_6", "B", 6, null, new BigDecimal("25"));
        assertThatThrownBy(() -> product.replacePriceTiers(List.of(duplicateA, duplicateB)))
                .isInstanceOf(IllegalArgumentException.class);

        // Clearing all tiers works cleanly
        product.replacePriceTiers(List.of());
        assertThat(product.getPriceTiers()).isEmpty();
    }
}
