package com.rafaga.backend.catalog.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.application.port.ProductSearchFilter;
import com.rafaga.backend.catalog.application.port.ProductStockStatusLookup;
import com.rafaga.backend.catalog.application.port.StockStatusFilter;
import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class ProductStockAndImageLookupTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    private CatalogStore store;
    private StorefrontProductImageLookup imageLookup;
    private ProductStockStatusLookup stockLookup;
    private ProductService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        TenantContext.setCurrentTenantId("tenant-1");
        store = mock(CatalogStore.class);
        imageLookup = mock(StorefrontProductImageLookup.class);
        stockLookup = mock(ProductStockStatusLookup.class);

        ObjectProvider<StorefrontProductImageLookup> imgProvider = mock(ObjectProvider.class);
        when(imgProvider.getIfAvailable()).thenReturn(imageLookup);
        ObjectProvider<ProductStockStatusLookup> stockProvider = mock(ObjectProvider.class);
        when(stockProvider.getIfAvailable()).thenReturn(stockLookup);

        service = new ProductService(
                store, mock(ApplicationEventPublisher.class), null, imgProvider, stockProvider,
                Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void searchProductsFiltersByStockStatusAndPopulatesPrimaryImageUrl() {
        Product p1 = new Product("tenant-1", "SKU-1", "Camisa", "Desc", new BigDecimal("50000"), NOW);
        UUID p1Id = UUID.randomUUID();
        ReflectionTestUtils.setField(p1, "id", p1Id);

        when(stockLookup.findProductIdsByStockStatus("tenant-1", StockStatusFilter.LOW_STOCK))
                .thenReturn(Set.of(p1Id));
        when(store.searchProducts(eq("tenant-1"), any(ProductSearchFilter.class), any()))
                .thenReturn(new PageImpl<>(List.of(p1)));
        when(imageLookup.findByProductIds(List.of(p1Id))).thenReturn(Map.of(
                p1Id, List.of(
                        new StorefrontProductImageLookup.Image("https://img/sec.webp", "image/webp", 400, 400, 1, false),
                        new StorefrontProductImageLookup.Image("https://img/main.webp", "image/webp", 800, 800, 0, true))));

        ProductSearchFilter filter = new ProductSearchFilter(null, null, null, StockStatusFilter.LOW_STOCK);
        assertThat(filter.isEmpty()).isFalse();

        Page<ProductView> result = service.searchProducts(filter, PageRequest.of(0, 10));
        assertThat(result.getContent()).hasSize(1);
        assertThat(result.getContent().get(0).primaryImageUrl()).isEqualTo("https://img/main.webp");
    }

    @Test
    void getProductByIdPopulatesFallbackFirstImageWhenNoPrimaryFlag() {
        Product p1 = new Product("tenant-1", "SKU-2", "Pantalón", "Desc", new BigDecimal("80000"), NOW);
        UUID p1Id = UUID.randomUUID();
        ReflectionTestUtils.setField(p1, "id", p1Id);
        when(store.findProduct(p1Id, "tenant-1")).thenReturn(Optional.of(p1));
        when(imageLookup.findByProductIds(List.of(p1Id))).thenReturn(Map.of(
                p1Id, List.of(new StorefrontProductImageLookup.Image("https://img/first.webp", "image/webp", 400, 400, 0, false))));

        ProductView view = service.getProductById(p1Id);
        assertThat(view.primaryImageUrl()).isEqualTo("https://img/first.webp");
    }
}
