package com.rafaga.backend.catalog.application.service.storefront;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.port.CatalogStore;
import com.rafaga.backend.catalog.application.port.ProductSearchFilter;
import com.rafaga.backend.catalog.application.port.StorefrontProductImageLookup;
import com.rafaga.backend.catalog.application.service.CategoryService;
import com.rafaga.backend.catalog.domain.model.Category;
import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.common.application.tenant.TenantContext;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class StorefrontCatalogServiceTest {

    private static final String TENANT_ID = "storefront-test";

    @Mock
    private CatalogStore store;
    @Mock
    private CategoryService categoryService;
    @Mock
    private StorefrontProductImageLookup productImageLookup;

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void listProducts_includesEveryPublicImageForEachProduct() {
        TenantContext.setCurrentTenantId(TENANT_ID);
        Product product = activeProduct();
        StorefrontProductImageLookup.Image primary = new StorefrontProductImageLookup.Image(
                "https://media.example/primary.webp", "image/webp", 800, 600, 0, true);
        StorefrontProductImageLookup.Image secondary = new StorefrontProductImageLookup.Image(
                "https://media.example/secondary.webp", "image/webp", 640, 480, 1, false);
        StorefrontCatalogService service = new StorefrontCatalogService(
                store, categoryService, productImageLookup);

        when(store.findActiveProducts(TENANT_ID, PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(product)));
        when(productImageLookup.findByProductIds(List.of(product.getId())))
                .thenReturn(Map.of(product.getId(), List.of(primary, secondary)));

        StorefrontProductResponse response = service.listProducts(PageRequest.of(0, 20))
                .getContent()
                .getFirst();

        assertThat(response.images()).hasSize(2);
        assertThat(response.images().getFirst().url())
                .isEqualTo("https://media.example/primary.webp");
        assertThat(response.images().get(1).primary()).isFalse();
    }

    @Test
    void listProducts_filtersActiveProductsByQueryAndCategorySlug() {
        TenantContext.setCurrentTenantId(TENANT_ID);
        Product product = activeProduct();
        UUID categoryId = UUID.randomUUID();
        Category category = new Category(TENANT_ID, "Libros", "libros", null, 0);
        ReflectionTestUtils.setField(category, "id", categoryId);
        StorefrontCatalogService service = new StorefrontCatalogService(
                store, categoryService, productImageLookup);

        when(store.findCategoryBySlug("libros", TENANT_ID)).thenReturn(Optional.of(category));
        when(store.findCategoryBySlug("missing", TENANT_ID)).thenReturn(Optional.empty());
        when(store.searchProducts(
                TENANT_ID,
                new ProductSearchFilter("book", ProductStatus.ACTIVE, categoryId),
                PageRequest.of(0, 20)))
                .thenReturn(new PageImpl<>(List.of(product)));
        when(productImageLookup.findByProductIds(List.of(product.getId()))).thenReturn(Map.of());

        var matched = service.listProducts("  book ", null, "libros", PageRequest.of(0, 20));
        assertThat(matched.getContent()).hasSize(1);
        assertThat(matched.getContent().getFirst().name()).isEqualTo("Public book");

        var empty = service.listProducts("book", null, "missing", PageRequest.of(0, 20));
        assertThat(empty.getContent()).isEmpty();
    }

    @Test
    void listFeaturedProducts_returnsActiveFeaturedWithImagesAndClampsLimit() {
        TenantContext.setCurrentTenantId(TENANT_ID);
        Product product = activeProduct();
        product.setFeatured(true, Instant.parse("2026-01-02T00:00:00Z"));
        StorefrontProductImageLookup.Image primary = new StorefrontProductImageLookup.Image(
                "https://media.example/featured.webp", "image/webp", 800, 1000, 0, true);
        StorefrontCatalogService service = new StorefrontCatalogService(
                store, categoryService, productImageLookup);

        when(store.findFeaturedActiveProducts(TENANT_ID, 6)).thenReturn(List.of(product));
        when(store.findFeaturedActiveProducts(TENANT_ID, 20)).thenReturn(List.of());
        when(productImageLookup.findByProductIds(List.of(product.getId())))
                .thenReturn(Map.of(product.getId(), List.of(primary)));

        List<StorefrontProductResponse> defaultLimit = service.listFeaturedProducts(0);
        assertThat(defaultLimit).hasSize(1);
        assertThat(defaultLimit.getFirst().featured()).isTrue();
        assertThat(defaultLimit.getFirst().images()).hasSize(1);

        List<StorefrontProductResponse> capped = service.listFeaturedProducts(100);
        assertThat(capped).isEmpty();

        StorefrontProductResponse legacyCtor = new StorefrontProductResponse(
                product.getId(), "SKU", "Name", null, BigDecimal.TEN, List.of(), List.of(), List.of());
        assertThat(legacyCtor.featured()).isFalse();
    }

    @Test
    void getProductBySlugAndAdvancedFiltersExposeAttributesAndPriceTiers() {
        TenantContext.setCurrentTenantId(TENANT_ID);
        Product product = activeProduct();
        product.setSlug("blazer-marfil");
        product.setCompareAtPrice(new BigDecimal("49.99"));
        com.rafaga.backend.catalog.domain.model.ProductVariant variant =
                new com.rafaga.backend.catalog.domain.model.ProductVariant(
                        product, "BOOK-1-M", "Talla M", Map.of("talla", "M", "color", "Marfil"), BigDecimal.ZERO);
        product.addVariant(variant);
        product.replacePriceTiers(List.of(
                new com.rafaga.backend.catalog.domain.model.ProductPriceTier(
                        product, "WHOLESALE_6", "Mayorista 6+", 6, null, new BigDecimal("25"))));

        StorefrontCatalogService service = new StorefrontCatalogService(
                store, categoryService, productImageLookup);
        when(store.findActiveProductBySlug("blazer-marfil", TENANT_ID)).thenReturn(Optional.of(product));
        when(store.searchProducts(
                org.mockito.ArgumentMatchers.eq(TENANT_ID),
                org.mockito.ArgumentMatchers.any(ProductSearchFilter.class),
                org.mockito.ArgumentMatchers.eq(PageRequest.of(0, 20))))
                .thenReturn(new PageImpl<>(List.of(product)));
        when(productImageLookup.findByProductIds(List.of(product.getId()))).thenReturn(Map.of());

        StorefrontProductResponse bySlug = service.getProductBySlug("blazer-marfil");
        assertThat(bySlug.slug()).isEqualTo("blazer-marfil");
        assertThat(bySlug.compareAtPrice()).isEqualByComparingTo("49.99");
        assertThat(bySlug.available()).isTrue();
        assertThat(bySlug.variants().getFirst().attributes()).containsEntry("talla", "M");
        assertThat(bySlug.priceTiers()).hasSize(1);
        assertThat(bySlug.priceTiers().getFirst().tierCode()).isEqualTo("WHOLESALE_6");

        var filtered = service.listProducts(
                null, null, null, new BigDecimal("10"), new BigDecimal("100"),
                "talla", "M", Boolean.TRUE, PageRequest.of(0, 20));
        assertThat(filtered.getContent()).hasSize(1);
    }

    private Product activeProduct() {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        Product product = new Product(TENANT_ID, "BOOK-1", "Public book", null,
                new BigDecimal("34.99"), now);
        ReflectionTestUtils.setField(product, "id", UUID.randomUUID());
        product.update("Public book", null, new BigDecimal("34.99"), ProductStatus.ACTIVE, now);
        return product;
    }
}
