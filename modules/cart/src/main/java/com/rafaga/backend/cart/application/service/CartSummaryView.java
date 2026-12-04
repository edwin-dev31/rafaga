package com.rafaga.backend.cart.application.service;

import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartItem;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record CartSummaryView(
        UUID id,
        OwnerType ownerType,
        UUID customerId,
        String customerName,
        String customerEmail,
        CartStatus status,
        int itemCount,
        BigDecimal total,
        UUID orderId,
        String orderPublicToken,
        Instant createdAt,
        Instant updatedAt) {

    public static CartSummaryView from(Cart cart, String customerName, String customerEmail) {
        int count = cart.getItems().stream().mapToInt(CartItem::getQuantity).sum();
        return new CartSummaryView(
                cart.getId(),
                cart.getOwnerType(),
                cart.getCustomerId(),
                customerName,
                customerEmail,
                cart.getStatus(),
                count,
                cart.getTotal(),
                cart.getOrderId(),
                cart.getOrderPublicToken(),
                cart.getCreatedAt(),
                cart.getUpdatedAt());
    }
}
