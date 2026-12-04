package com.rafaga.backend.cart.infrastructure.persistence;

import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartStatus;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

interface CartRepository extends JpaRepository<Cart, UUID>, JpaSpecificationExecutor<Cart> {
    Optional<Cart> findByIdAndTenantId(UUID id, String tenantId);
    Optional<Cart> findByTenantIdAndCustomerIdAndStatus(
            String tenantId, UUID customerId, CartStatus status);
    Optional<Cart> findByTenantIdAndGuestSessionHashAndStatus(
            String tenantId, String guestSessionHash, CartStatus status);
}
