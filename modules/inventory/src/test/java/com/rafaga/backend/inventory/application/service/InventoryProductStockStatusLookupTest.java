package com.rafaga.backend.inventory.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.port.StockStatusFilter;
import com.rafaga.backend.inventory.application.port.StockStore;
import com.rafaga.backend.inventory.domain.model.StockLevel;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InventoryProductStockStatusLookupTest {

    @Test
    void classifiesOutOfStockLowStockAndInStockProducts() {
        StockStore store = mock(StockStore.class);
        Instant now = Instant.parse("2026-12-04T12:00:00Z");

        UUID outId = UUID.randomUUID();
        StockLevel outLevel = new StockLevel("t1", outId, null, now);

        UUID lowId = UUID.randomUUID();
        StockLevel lowLevel = new StockLevel("t1", lowId, null, now);
        lowLevel.adjust(3, now);
        lowLevel.updateThresholds(5, 20, now);

        UUID healthyId = UUID.randomUUID();
        StockLevel healthyLevel = new StockLevel("t1", healthyId, null, now);
        healthyLevel.adjust(25, now);
        healthyLevel.updateThresholds(5, 20, now);

        when(store.findAllLevels("t1")).thenReturn(List.of(outLevel, lowLevel, healthyLevel));

        InventoryProductStockStatusLookup lookup = new InventoryProductStockStatusLookup(store);
        assertThat(lookup.findProductIdsByStockStatus("t1", StockStatusFilter.OUT_OF_STOCK))
                .containsExactly(outId);
        assertThat(lookup.findProductIdsByStockStatus("t1", StockStatusFilter.LOW_STOCK))
                .containsExactly(lowId);
        assertThat(lookup.findProductIdsByStockStatus("t1", StockStatusFilter.IN_STOCK))
                .containsExactlyInAnyOrder(lowId, healthyId);
    }
}
