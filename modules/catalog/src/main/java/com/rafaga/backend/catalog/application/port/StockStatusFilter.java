package com.rafaga.backend.catalog.application.port;

@org.springframework.modulith.NamedInterface("api")
public enum StockStatusFilter {
    IN_STOCK,
    LOW_STOCK,
    OUT_OF_STOCK
}
