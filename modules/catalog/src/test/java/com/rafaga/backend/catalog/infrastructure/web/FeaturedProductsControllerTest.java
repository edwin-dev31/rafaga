package com.rafaga.backend.catalog.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.command.CreateProduct;
import com.rafaga.backend.catalog.application.command.UpdateProduct;
import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.catalog.application.service.storefront.StorefrontCatalogService;
import com.rafaga.backend.catalog.application.service.storefront.StorefrontProductResponse;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.catalog.infrastructure.web.storefront.StorefrontCatalogController;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class FeaturedProductsControllerTest {

    @Test
    void productControllerSupportsFeaturedOnCreateUpdateAndPatch() {
        ProductService productService = mock(ProductService.class);
        ProductController controller = new ProductController(productService);
        UUID productId = UUID.randomUUID();
        Instant now = Instant.parse("2026-01-01T00:00:00Z");
        ProductView view = new ProductView(
                productId, "SKU-1", "Blazer", "Lino", BigDecimal.valueOf(289000),
                ProductStatus.ACTIVE, Set.of(), List.of(), now, now, null, true);

        when(productService.createProduct(any(CreateProduct.class))).thenReturn(view);
        when(productService.updateProduct(eq(productId), any(UpdateProduct.class))).thenReturn(view);
        when(productService.setFeatured(productId, true)).thenReturn(view);

        ProductController.CreateRequest legacyCreate = new ProductController.CreateRequest(
                "SKU-1", "Blazer", "Lino", BigDecimal.valueOf(289000), Set.of(), List.of());
        assertThat(legacyCreate.featured()).isFalse();
        assertThat(controller.create(legacyCreate).featured()).isTrue();

        ProductController.UpdateRequest legacyUpdate = new ProductController.UpdateRequest(
                "Blazer", "Lino", BigDecimal.valueOf(289000), ProductStatus.ACTIVE, Set.of());
        assertThat(legacyUpdate.featured()).isNull();
        assertThat(controller.update(productId, legacyUpdate).featured()).isTrue();

        ProductView patched = controller.updateFeatured(productId, new ProductController.FeaturedRequest(true));
        assertThat(patched.featured()).isTrue();
        verify(productService).setFeatured(productId, true);
    }

    @Test
    void storefrontCatalogControllerReturnsFeaturedProducts() {
        StorefrontCatalogService storefrontService = mock(StorefrontCatalogService.class);
        StorefrontCatalogController controller = new StorefrontCatalogController(storefrontService);
        StorefrontProductResponse item = new StorefrontProductResponse(
                UUID.randomUUID(), "SKU-1", "Blazer", "Lino", BigDecimal.valueOf(289000),
                List.of(), List.of(), List.of(), true);

        when(storefrontService.listFeaturedProducts(3)).thenReturn(List.of(item));

        var response = controller.listFeaturedProducts(3);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).containsExactly(item);

        when(storefrontService.getProductBySlug("blazer-marfil")).thenReturn(item);
        var bySlug = controller.getProductBySlug("blazer-marfil");
        assertThat(bySlug.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(bySlug.getBody()).isEqualTo(item);

        when(storefrontService.listProducts(
                any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new org.springframework.data.domain.PageImpl<>(List.of(item)));
        var filtered = controller.listProducts(
                null, null, null, BigDecimal.ONE, BigDecimal.TEN, "talla", "M", Boolean.TRUE,
                org.springframework.data.domain.PageRequest.of(0, 20));
        assertThat(filtered.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(filtered.getBody().content()).hasSize(1);
    }
}
