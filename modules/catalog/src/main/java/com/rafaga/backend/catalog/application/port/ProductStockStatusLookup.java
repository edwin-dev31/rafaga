package com.rafaga.backend.catalog.application.port;

import java.util.Set;
import java.util.UUID;

/**
 * Port implemented by the inventory module to filter catalog products by stock status
 * without creating a dependency from catalog to inventory.
 */
@org.springframework.modulith.NamedInterface("api")
public interface ProductStockStatusLookup {
    Set<UUID> findProductIdsByStockStatus(String tenantId, StockStatusFilter status);
}
