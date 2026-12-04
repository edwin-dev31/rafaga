package com.rafaga.backend.cart.infrastructure.persistence;

import com.rafaga.backend.cart.application.port.CartStore;
import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

@Repository
class JpaCartStore implements CartStore {

    private final CartRepository carts;

    JpaCartStore(CartRepository carts) { this.carts = carts; }

    @Override
    public Cart save(Cart cart) { return carts.saveAndFlush(cart); }

    @Override
    public Optional<Cart> find(UUID cartId, String tenantId) {
        return carts.findByIdAndTenantId(cartId, tenantId);
    }

    @Override
    public Optional<Cart> findActiveByCustomer(String tenantId, UUID customerId) {
        return carts.findByTenantIdAndCustomerIdAndStatus(tenantId, customerId, CartStatus.ACTIVE);
    }

    @Override
    public Optional<Cart> findActiveByGuestSession(String tenantId, String guestSessionHash) {
        return carts.findByTenantIdAndGuestSessionHashAndStatus(tenantId, guestSessionHash, CartStatus.ACTIVE);
    }

    @Override
    public Page<Cart> findAll(
            String tenantId,
            CartStatus status,
            OwnerType ownerType,
            UUID customerId,
            Pageable pageable) {
        Specification<Cart> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }
            if (ownerType != null) {
                predicates.add(cb.equal(root.get("ownerType"), ownerType));
            }
            if (customerId != null) {
                predicates.add(cb.equal(root.get("customerId"), customerId));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return carts.findAll(spec, pageable);
    }
}
