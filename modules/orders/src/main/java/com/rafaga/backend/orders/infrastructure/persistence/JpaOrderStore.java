package com.rafaga.backend.orders.infrastructure.persistence;

import com.rafaga.backend.orders.application.port.OrderSearchFilter;
import com.rafaga.backend.orders.application.port.OrderStore;
import com.rafaga.backend.orders.domain.model.Order;
import com.rafaga.backend.orders.domain.model.OrderLine;
import com.rafaga.backend.orders.domain.model.OrderStatus;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

@Repository
class JpaOrderStore implements OrderStore {
    private final OrderRepository orders;

    JpaOrderStore(OrderRepository orders) { this.orders = orders; }

    public Order save(Order order) { return orders.saveAndFlush(order); }

    public Optional<Order> find(UUID orderId, String tenantId) {
        return orders.findByIdAndTenantId(orderId, tenantId);
    }

    @Override
    public Optional<Order> findByCartId(String tenantId, UUID cartId) {
        return orders.findByTenantIdAndCartId(tenantId, cartId);
    }

    @Override
    public Optional<Order> findByPublicToken(String tenantId, String publicToken) {
        return orders.findByTenantIdAndPublicToken(tenantId, publicToken);
    }

    public Page<Order> findAll(String tenantId, Pageable pageable) {
        return orders.findAllByTenantId(tenantId, pageable);
    }

    @Override
    public Page<Order> findAll(String tenantId, OrderSearchFilter filter, Pageable pageable) {
        if (filter == null || filter.isEmpty()) {
            return orders.findAllByTenantId(tenantId, pageable);
        }
        Specification<Order> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("tenantId"), tenantId));
            if (filter.status() != null) {
                predicates.add(cb.equal(root.get("status"), filter.status()));
            }
            if (filter.customerId() != null) {
                predicates.add(cb.equal(root.get("customerId"), filter.customerId()));
            }
            if (filter.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), filter.from()));
            }
            if (filter.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), filter.to()));
            }
            if (filter.query() != null && !filter.query().isBlank()) {
                String trimmed = filter.query().trim();
                String pattern = "%" + trimmed.toLowerCase(Locale.ROOT) + "%";
                Join<Order, OrderLine> linesJoin = root.join("lines", JoinType.LEFT);
                List<Predicate> textPredicates = new ArrayList<>();
                textPredicates.add(cb.like(cb.lower(root.get("publicToken")), pattern));
                textPredicates.add(cb.like(cb.lower(linesJoin.get("sku")), pattern));
                textPredicates.add(cb.like(cb.lower(linesJoin.get("productName")), pattern));
                try {
                    UUID parsedId = UUID.fromString(trimmed);
                    textPredicates.add(cb.equal(root.get("id"), parsedId));
                    textPredicates.add(cb.equal(root.get("customerId"), parsedId));
                } catch (IllegalArgumentException ignored) {
                    // Not a UUID literal; match text fields only
                }
                predicates.add(cb.or(textPredicates.toArray(Predicate[]::new)));
                if (query != null) {
                    query.distinct(true);
                }
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return orders.findAll(spec, pageable);
    }

    public List<Order> findByCustomer(String tenantId, UUID customerId) {
        return orders.findByTenantIdAndCustomerId(tenantId, customerId);
    }

    public List<Order> findByStatus(String tenantId, OrderStatus status) {
        return orders.findByTenantIdAndStatus(tenantId, status);
    }
}
