package com.rafaga.backend.orders.infrastructure.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.service.ProductService;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.common.domain.event.OrderCancelledEvent;
import com.rafaga.backend.common.domain.event.StockReservationExpiredEvent;
import com.rafaga.backend.inventory.application.service.ReservationView;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.inventory.domain.model.ReservationStatus;
import com.rafaga.backend.orders.application.port.OrderStore;
import com.rafaga.backend.orders.application.service.OrderService;
import com.rafaga.backend.orders.domain.model.Order;
import com.rafaga.backend.orders.domain.model.OrderStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

class ReservationExpiredEventHandlerTest {
    private static final String TENANT = "tenant-a";
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private OrderStore store;
    private StockService stock;
    private ApplicationEventPublisher events;
    private ReservationExpiredEventHandler handler;

    @BeforeEach
    void setUp() {
        store = mock(OrderStore.class);
        ProductService products = mock(ProductService.class);
        stock = mock(StockService.class);
        events = mock(ApplicationEventPublisher.class);
        OrderService service = new OrderService(store, products, stock, events);
        handler = new ReservationExpiredEventHandler(service);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void cancelsPendingOrderAndReleasesSiblingReservationsWhenReservationExpires() {
        Order order = Order.fromCart(TENANT, UUID.randomUUID(), null, NOW);
        order.addLine(UUID.randomUUID(), null, 1, new BigDecimal("10.00"));
        UUID siblingReservationId = UUID.randomUUID();
        ReservationView sibling = new ReservationView(
                siblingReservationId, UUID.randomUUID(), null, 2, order.getId().toString(),
                ReservationStatus.ACTIVE, NOW, NOW.plusSeconds(1800));

        when(store.find(order.getId(), TENANT)).thenReturn(Optional.of(order));
        when(stock.getActiveReservations(order.getId().toString())).thenReturn(List.of(sibling));
        when(store.save(order)).thenReturn(order);

        handler.onReservationExpired(
                new StockReservationExpiredEvent(UUID.randomUUID(), TENANT, order.getId().toString()));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELLED);
        verify(stock).releaseReservation(siblingReservationId);
        verify(store).save(order);
        verify(events).publishEvent(new OrderCancelledEvent(order.getId(), TENANT));
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    void doesNotCancelConfirmedOrderWhenLateExpirationEventArrives() {
        Order order = Order.fromCart(TENANT, UUID.randomUUID(), null, NOW);
        order.addLine(UUID.randomUUID(), null, 1, new BigDecimal("10.00"));
        order.confirm(NOW.plusSeconds(30));

        when(store.find(order.getId(), TENANT)).thenReturn(Optional.of(order));

        handler.onReservationExpired(
                new StockReservationExpiredEvent(UUID.randomUUID(), TENANT, order.getId().toString()));

        assertThat(order.getStatus()).isEqualTo(OrderStatus.CONFIRMED);
        verify(stock, never()).releaseReservation(any());
        verify(store, never()).save(any());
        verify(events, never()).publishEvent(any());
    }

    @Test
    void ignoresNonUuidReservationReference() {
        handler.onReservationExpired(new StockReservationExpiredEvent(UUID.randomUUID(), TENANT, "manual-hold-1"));

        verify(store, never()).find(any(), any());
        verify(events, never()).publishEvent(any());
    }
}
