package com.rafaga.backend.orders.infrastructure.events;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.common.domain.event.StockReservationExpiredEvent;
import com.rafaga.backend.orders.application.service.OrderService;
import java.util.UUID;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Cancels pending orders when their stock reservation expires, releasing any
 * sibling reservations on the same order within the expiration transaction.
 */
@Component
class ReservationExpiredEventHandler {
    private final OrderService orders;

    ReservationExpiredEventHandler(OrderService orders) {
        this.orders = orders;
    }

    @EventListener
    void onReservationExpired(StockReservationExpiredEvent event) {
        UUID orderId = parseOrderId(event.referenceId());
        if (orderId == null) {
            return;
        }
        String previousTenant = TenantContext.isSet() ? TenantContext.getCurrentTenantId() : null;
        boolean switched = event.tenantId() != null && !event.tenantId().equals(previousTenant);
        if (switched) {
            TenantContext.setCurrentTenantId(event.tenantId());
        }
        try {
            orders.cancelExpiredOrder(orderId);
        } finally {
            if (switched) {
                if (previousTenant == null) {
                    TenantContext.clear();
                } else {
                    TenantContext.setCurrentTenantId(previousTenant);
                }
            }
        }
    }

    private static UUID parseOrderId(String referenceId) {
        if (referenceId == null || referenceId.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(referenceId.trim());
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }
}
