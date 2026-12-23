package com.rafaga.backend.catalog.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.command.UpdateProduct;
import com.rafaga.backend.catalog.application.exception.CatalogConflictException;
import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.domain.event.ProductCreatedEvent;
import com.rafaga.backend.catalog.domain.event.ProductDeletedEvent;
import com.rafaga.backend.catalog.domain.event.ProductUpdatedEvent;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

class ProductServiceTest {
    private final CatalogStore store = mock(CatalogStore.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final ProductService service = new ProductService(store, events);

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void publishesLifecycleEventsWithTheCurrentTenant() {
        TenantContext.setCurrentTenantId("tenant-a");
        UUID productId = UUID.randomUUID();
        when(store.findProductBySku("SKU-1", "tenant-a")).thenReturn(Optional.empty());
        when(store.saveProduct(any(Product.class))).thenAnswer(invocation -> {
            Product product = invocation.getArgument(0);
            ReflectionTestUtils.setField(product, "id", productId);
            return product;
        });

        ProductView created = service.createProduct(new CreateProduct(
                "SKU-1", "Coffee", null, BigDecimal.TEN, Set.of(), List.of()));
        assertThat(created.id()).isEqualTo(productId);
        verify(events).publishEvent(new ProductCreatedEvent(productId, "tenant-a", "SKU-1"));

        when(store.findProduct(productId, "tenant-a")).thenReturn(Optional.of(
                new Product("tenant-a", "SKU-1", "Coffee", null, BigDecimal.TEN,
                        java.time.Instant.parse("2026-01-01T00:00:00Z"))));
        service.updateProduct(productId, new UpdateProduct(
                "Coffee Premium", null, BigDecimal.valueOf(12), ProductStatus.ACTIVE, null));
        org.mockito.ArgumentCaptor<ProductUpdatedEvent> updated =
                org.mockito.ArgumentCaptor.forClass(ProductUpdatedEvent.class);
        verify(events).publishEvent(updated.capture());
        assertThat(updated.getValue().tenantId()).isEqualTo("tenant-a");
        assertThat(updated.getValue().changes()).containsEntry("name", "Coffee Premium");

        service.deleteProduct(productId);
        verify(events).publishEvent(new ProductDeletedEvent(productId, "tenant-a"));
    }

    @Test
    void rejectsDuplicateSkuWithinCurrentTenant() {
        TenantContext.setCurrentTenantId("tenant-a");
        when(store.findProductBySku("SKU-1", "tenant-a")).thenReturn(Optional.of(mock(Product.class)));

        assertThatThrownBy(() -> service.createProduct(new CreateProduct(
                "SKU-1", "Coffee", null, BigDecimal.ONE, Set.of(), List.of())))
                .isInstanceOf(CatalogConflictException.class);
    }

    @Test
    void createsUpdatesAndTogglesFeaturedFlag() {
        TenantContext.setCurrentTenantId("tenant-a");
        UUID productId = UUID.randomUUID();
        when(store.findProductBySku("SKU-FEAT", "tenant-a")).thenReturn(Optional.empty());
        when(store.saveProduct(any(Product.class))).thenAnswer(invocation -> {
            Product saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", productId);
            return saved;
        });

        ProductView created = service.createProduct(new CreateProduct(
                "SKU-FEAT", "Blazer", "Lino", BigDecimal.valueOf(289000), Set.of(), List.of(), true));
        assertThat(created.featured()).isTrue();

        Product persisted = new Product("tenant-a", "SKU-FEAT", "Blazer", "Lino",
                BigDecimal.valueOf(289000), java.time.Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(persisted, "id", productId);
        persisted.setFeatured(true, java.time.Instant.parse("2026-01-01T00:00:00Z"));
        when(store.findProduct(productId, "tenant-a")).thenReturn(Optional.of(persisted));

        ProductView updated = service.updateProduct(productId, new UpdateProduct(
                "Blazer Marfil", "Lino", BigDecimal.valueOf(289000), ProductStatus.ACTIVE, null, false));
        assertThat(updated.featured()).isFalse();

        ProductView toggled = service.setFeatured(productId, true);
        assertThat(toggled.featured()).isTrue();

        ProductView legacyView = new ProductView(
                productId, "SKU-FEAT", "Blazer", null, BigDecimal.TEN, ProductStatus.ACTIVE,
                Set.of(), List.of(), persisted.getCreatedAt(), persisted.getUpdatedAt(), "https://img/1.webp");
        assertThat(legacyView.featured()).isFalse();
    }

    @Test
    void createsAndUpdatesProductWithSlugCompareAtPriceAndPriceTiers() {
        TenantContext.setCurrentTenantId("tenant-a");
        UUID productId = UUID.randomUUID();
        when(store.findProductBySku("SKU-TIER", "tenant-a")).thenReturn(Optional.empty());
        when(store.findProductBySlug("blazer-lino-marfil", "tenant-a")).thenReturn(Optional.empty());
        when(store.saveProduct(any(Product.class))).thenAnswer(invocation -> {
            Product saved = invocation.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", productId);
            return saved;
        });

        CreateProduct.PriceTier tier6 = new CreateProduct.PriceTier(
                "WHOLESALE_6", "Mayorista 6+", 6, null, new BigDecimal("25"));
        ProductView created = service.createProduct(new CreateProduct(
                "SKU-TIER", "Blazer Lino", "Desc", new BigDecimal("200000"),
                Set.of(), List.of(), true, "Blazer Lino Marfil", new BigDecimal("250000"), 1, List.of(tier6)));

        assertThat(created.slug()).isEqualTo("blazer-lino-marfil");
        assertThat(created.compareAtPrice()).isEqualByComparingTo("250000");
        assertThat(created.featuredOrder()).isEqualTo(1);
        assertThat(created.priceTiers()).hasSize(1);

        Product persisted = new Product("tenant-a", "SKU-TIER", "Blazer Lino", "Desc",
                new BigDecimal("200000"), java.time.Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(persisted, "id", productId);
        when(store.findProduct(productId, "tenant-a")).thenReturn(Optional.of(persisted));
        when(store.findProductBySlug("blazer-updated", "tenant-a")).thenReturn(Optional.empty());

        ProductView updated = service.updateProduct(productId, new UpdateProduct(
                "Blazer Lino V2", "Desc", new BigDecimal("210000"), ProductStatus.ACTIVE,
                Set.of(), true, "blazer-updated", new BigDecimal("260000"), 2, List.of(tier6)));
        assertThat(updated.slug()).isEqualTo("blazer-updated");
        assertThat(updated.featuredOrder()).isEqualTo(2);

        Product another = new Product("tenant-a", "SKU-OTHER", "Other", null,
                BigDecimal.TEN, java.time.Instant.parse("2026-01-01T00:00:00Z"));
        ReflectionTestUtils.setField(another, "id", UUID.randomUUID());
        when(store.findProductBySlug("taken-slug", "tenant-a")).thenReturn(Optional.of(another));
        assertThatThrownBy(() -> service.updateProduct(productId, new UpdateProduct(
                "Blazer", null, BigDecimal.TEN, ProductStatus.ACTIVE, null, null, "taken-slug", null, null, null)))
                .isInstanceOf(CatalogConflictException.class);

        when(store.findProductBySku("SKU-DUP-2", "tenant-a")).thenReturn(Optional.empty());
        when(store.findProductBySlug("blazer-lino", "tenant-a")).thenReturn(Optional.of(another));
        when(store.findProductBySlug("blazer-lino-sku-dup-2", "tenant-a")).thenReturn(Optional.empty());
        ProductView autoSuffixed = service.createProduct(new CreateProduct(
                "SKU-DUP-2", "Blazer Lino", null, BigDecimal.TEN, Set.of(), List.of()));
        assertThat(autoSuffixed.slug()).isEqualTo("blazer-lino-sku-dup-2");
    }
}
