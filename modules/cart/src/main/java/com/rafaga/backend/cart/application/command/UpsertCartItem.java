package com.rafaga.backend.cart.application.command;

import com.rafaga.backend.cart.domain.model.CartItem;
import java.util.Objects;
import java.util.UUID;

public record UpsertCartItem(UUID customerId, UUID productId, UUID variantId, int quantity) {
    public UpsertCartItem {
        Objects.requireNonNull(customerId, "customerId must not be null");
        Objects.requireNonNull(productId, "productId must not be null");
        if (quantity <= 0 || quantity > CartItem.MAX_QUANTITY) {
            throw new IllegalArgumentException("Quantity must be between 1 and " + CartItem.MAX_QUANTITY);
        }
    }
}
