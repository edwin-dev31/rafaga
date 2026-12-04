package com.rafaga.backend.inventory.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.inventory.application.port.StockStore;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.inventory.domain.model.StockLevel;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StockThresholdsTest {

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void updatesReorderLevelAndQuantityViaController() throws Exception {
        TenantContext.setCurrentTenantId("tenant-1");
        StockStore store = mock(StockStore.class);
        UUID productId = UUID.randomUUID();
        StockLevel level = new StockLevel("tenant-1", productId, null, Instant.parse("2026-12-04T12:00:00Z"));
        when(store.lockLevel("tenant-1", productId, null)).thenReturn(Optional.of(level));
        when(store.saveLevel(any(StockLevel.class))).thenAnswer(inv -> inv.getArgument(0));

        StockService service = new StockService(store, mock(ProductService.class), mock(ApplicationEventPublisher.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StockController(service)).build();

        mvc.perform(put("/api/stock/" + productId + "/thresholds")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reorderLevel\":5,\"reorderQuantity\":25}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reorderLevel").value(5))
                .andExpect(jsonPath("$.reorderQuantity").value(25));

        assertThat(level.getReorderLevel()).isEqualTo(5);
        assertThat(level.getReorderQuantity()).isEqualTo(25);
    }

    @Test
    void rejectsNegativeThresholdsInDomain() {
        StockLevel level = new StockLevel("tenant-1", UUID.randomUUID(), null, Instant.now());
        assertThatThrownBy(() -> level.updateThresholds(-1, 10, Instant.now()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
