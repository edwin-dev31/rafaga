package com.rafaga.backend.orders.application.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class CreateOrderQuantityLimitTest {
    @Test
    void acceptsQuantityUpToMaximumOf99() {
        UUID productId = UUID.randomUUID();
        CreateOrder.Line line = new CreateOrder.Line(productId, null, 99);
        CreateOrder order = new CreateOrder(UUID.randomUUID(), List.of(line));

        assertThat(order.lines()).singleElement().extracting(CreateOrder.Line::quantity).isEqualTo(99);
    }

    @Test
    void rejectsQuantityAbove99() {
        UUID productId = UUID.randomUUID();

        assertThatThrownBy(() -> new CreateOrder.Line(productId, null, 100))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("99");
    }

    @Test
    void rejectsNonPositiveQuantity() {
        UUID productId = UUID.randomUUID();

        assertThatThrownBy(() -> new CreateOrder.Line(productId, null, 0))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("positive");
    }
}
