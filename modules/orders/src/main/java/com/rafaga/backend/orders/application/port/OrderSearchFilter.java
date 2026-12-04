package com.rafaga.backend.orders.application.port;

import com.rafaga.backend.orders.domain.model.OrderStatus;
import java.time.Instant;
import java.util.UUID;

public record OrderSearchFilter(OrderStatus status, UUID customerId, Instant from, Instant to, String query) {
    public OrderSearchFilter(OrderStatus status, UUID customerId, Instant from, Instant to) {
        this(status, customerId, from, to, null);
    }

    public static OrderSearchFilter empty() {
        return new OrderSearchFilter(null, null, null, null, null);
    }

    public boolean isEmpty() {
        return status == null && customerId == null && from == null && to == null
                && (query == null || query.isBlank());
    }
}
