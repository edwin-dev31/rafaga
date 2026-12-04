package com.rafaga.backend.cart.application.port;

import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface CartStore {
    Cart save(Cart cart);
    Optional<Cart> find(UUID cartId, String tenantId);
    /** Returns the single ACTIVE cart for a customer, if any. */
    Optional<Cart> findActiveByCustomer(String tenantId, UUID customerId);
    /** Returns the single ACTIVE cart for a guest session, if any. */
    Optional<Cart> findActiveByGuestSession(String tenantId, String guestSessionHash);

    default Page<Cart> findAll(
            String tenantId,
            CartStatus status,
            OwnerType ownerType,
            UUID customerId,
            Pageable pageable) {
        return Page.empty(pageable);
    }
}
