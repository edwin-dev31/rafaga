package com.rafaga.backend.orders.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.orders.application.port.OrderSearchFilter;
import com.rafaga.backend.orders.domain.model.Order;
import com.rafaga.backend.orders.domain.model.OrderLine;
import com.rafaga.backend.orders.domain.model.OrderStatus;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

class JpaOrderStoreTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchBuildsTextAndUuidPredicatesWithDistinctQuery() {
        OrderRepository repo = mock(OrderRepository.class);
        when(repo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        JpaOrderStore store = new JpaOrderStore(repo);

        UUID customerId = UUID.randomUUID();
        UUID searchUuid = UUID.randomUUID();
        OrderSearchFilter filter = new OrderSearchFilter(
                OrderStatus.PENDING,
                customerId,
                Instant.parse("2026-01-01T00:00:00Z"),
                Instant.parse("2026-12-31T23:59:59Z"),
                " " + searchUuid + " ");

        store.findAll("tenant-1", filter, PageRequest.of(0, 20));

        ArgumentCaptor<Specification<Order>> specCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(repo).findAll(specCaptor.capture(), any(Pageable.class));

        Root<Order> root = mock(Root.class);
        CriteriaQuery<?> criteriaQuery = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Join<Order, OrderLine> join = mock(Join.class);
        Path path = mock(Path.class);
        Expression<String> lowered = mock(Expression.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(root.join("lines", JoinType.LEFT)).thenReturn((Join) join);
        when(join.get(anyString())).thenReturn(path);
        when(cb.lower(any())).thenReturn(lowered);
        when(cb.like(any(Expression.class), anyString())).thenReturn(predicate);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.greaterThanOrEqualTo(any(), any(Instant.class))).thenReturn(predicate);
        when(cb.lessThanOrEqualTo(any(), any(Instant.class))).thenReturn(predicate);
        when(cb.or(any(Predicate[].class))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        Predicate result = specCaptor.getValue().toPredicate(root, criteriaQuery, cb);
        assertThat(result).isSameAs(predicate);
        verify(criteriaQuery).distinct(true);
        verify(cb, org.mockito.Mockito.times(2)).equal(path, searchUuid);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchBuildsNonUuidTextPredicateWhenCriteriaQueryIsNullAndSkipsBlankQuery() {
        OrderRepository repo = mock(OrderRepository.class);
        when(repo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        JpaOrderStore store = new JpaOrderStore(repo);

        // Non-UUID text query with null CriteriaQuery
        store.findAll("tenant-1", new OrderSearchFilter(null, null, null, null, "SKU-123"), PageRequest.of(0, 10));
        ArgumentCaptor<Specification<Order>> specCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(repo).findAll(specCaptor.capture(), any(Pageable.class));

        Root<Order> root = mock(Root.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Join<Order, OrderLine> join = mock(Join.class);
        Path path = mock(Path.class);
        Expression<String> lowered = mock(Expression.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(root.join("lines", JoinType.LEFT)).thenReturn((Join) join);
        when(join.get(anyString())).thenReturn(path);
        when(cb.lower(any())).thenReturn(lowered);
        when(cb.like(any(Expression.class), eq("%sku-123%"))).thenReturn(predicate);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.or(any(Predicate[].class))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        assertThat(specCaptor.getValue().toPredicate(root, null, cb)).isSameAs(predicate);

        // Blank query skips join completely
        OrderRepository repo2 = mock(OrderRepository.class);
        when(repo2.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        new JpaOrderStore(repo2).findAll("tenant-1", new OrderSearchFilter(OrderStatus.PENDING, null, null, null, "   "), PageRequest.of(0, 10));
        ArgumentCaptor<Specification<Order>> blankCaptor = ArgumentCaptor.forClass(Specification.class);
        verify(repo2).findAll(blankCaptor.capture(), any(Pageable.class));

        Root<Order> root2 = mock(Root.class);
        when(root2.get(anyString())).thenReturn(path);
        assertThat(blankCaptor.getValue().toPredicate(root2, null, cb)).isSameAs(predicate);
        verify(root2, never()).join(anyString(), any(JoinType.class));
    }
}
