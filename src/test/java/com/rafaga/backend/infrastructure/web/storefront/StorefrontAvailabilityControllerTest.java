package com.rafaga.backend.infrastructure.web.storefront;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.catalog.application.service.ProductView;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import com.rafaga.backend.inventory.application.service.ProductStockSummaryView;
import com.rafaga.backend.inventory.application.service.StockService;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StorefrontAvailabilityControllerTest {

    @Test
    void returnsAvailabilityForActiveProduct() throws Exception {
        ProductService productService = mock(ProductService.class);
        StockService stockService = mock(StockService.class);
        UUID productId = UUID.randomUUID();
        when(productService.getProductById(productId)).thenReturn(productView(productId, ProductStatus.ACTIVE));
        when(stockService.getProductStockSummary(productId))
                .thenReturn(new ProductStockSummaryView(productId, 7, 0, 7, true, false, List.of()));

        mockMvc(productService, stockService)
                .perform(get("/api/storefront/products/{productId}/availability", productId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(productId.toString()))
                .andExpect(jsonPath("$.variants[0].availableQuantity").value(7))
                .andExpect(jsonPath("$.variants[0].inStock").value(true));
    }

    @Test
    void hidesDraftAndArchivedProductsFromPublicStorefrontAvailability() throws Exception {
        ProductService productService = mock(ProductService.class);
        StockService stockService = mock(StockService.class);
        UUID draftId = UUID.randomUUID();
        UUID archivedId = UUID.randomUUID();
        when(productService.getProductById(draftId)).thenReturn(productView(draftId, ProductStatus.DRAFT));
        when(productService.getProductById(archivedId)).thenReturn(productView(archivedId, ProductStatus.ARCHIVED));

        MockMvc mvc = mockMvc(productService, stockService);
        mvc.perform(get("/api/storefront/products/{productId}/availability", draftId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        mvc.perform(get("/api/storefront/products/{productId}/availability", archivedId))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verify(stockService, never()).getProductStockSummary(draftId);
        verify(stockService, never()).getProductStockSummary(archivedId);
    }

    private static ProductView productView(UUID productId, ProductStatus status) {
        Instant now = Instant.parse("2026-12-19T12:00:00Z");
        return new ProductView(
                productId, "Producto", "producto", "Desc",
                BigDecimal.TEN, status, Set.of(), List.of(), now, now);
    }

    private static MockMvc mockMvc(ProductService productService, StockService stockService) {
        return MockMvcBuilders.standaloneSetup(new StorefrontAvailabilityController(productService, stockService))
                .build();
    }
}
