package com.rafaga.backend.inventory.application.service;

import com.rafaga.backend.catalog.application.port.ProductStockStatusLookup;
import com.rafaga.backend.catalog.application.port.StockStatusFilter;
import com.rafaga.backend.inventory.application.port.StockStore;
import com.rafaga.backend.inventory.domain.model.StockLevel;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class InventoryProductStockStatusLookup implements ProductStockStatusLookup {
    private final StockStore store;

    public InventoryProductStockStatusLookup(StockStore store) {
        this.store = store;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> findProductIdsByStockStatus(String tenantId, StockStatusFilter status) {
        if (tenantId == null || status == null) {
            return Set.of();
        }
        List<StockLevel> allLevels = store.findAllLevels(tenantId);
        Map<UUID, List<StockLevel>> grouped = new LinkedHashMap<>();
        for (StockLevel level : allLevels) {
            grouped.computeIfAbsent(level.getProductId(), ignored -> new ArrayList<>()).add(level);
        }

        Set<UUID> matching = new LinkedHashSet<>();
        for (Map.Entry<UUID, List<StockLevel>> entry : grouped.entrySet()) {
            List<StockLevel> levels = entry.getValue();
            List<StockLevel> variants = levels.stream().filter(l -> l.getVariantId() != null).toList();
            List<StockLevel> activeScope = variants.isEmpty() ? levels : variants;
            int totalSellable = activeScope.stream().mapToInt(StockLevel::getAvailableQuantity).sum();
            boolean isLowStock = activeScope.stream()
                    .anyMatch(l -> l.getReorderLevel() > 0 && l.getAvailableQuantity() > 0
                            && l.getAvailableQuantity() <= l.getReorderLevel());

            boolean matches = switch (status) {
                case OUT_OF_STOCK -> totalSellable <= 0;
                case IN_STOCK -> totalSellable > 0;
                case LOW_STOCK -> totalSellable > 0 && isLowStock;
            };
            if (matches) {
                matching.add(entry.getKey());
            }
        }
        return matching;
    }
}
