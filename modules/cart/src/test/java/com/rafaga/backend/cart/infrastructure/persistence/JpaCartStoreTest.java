package com.rafaga.backend.cart.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.cart.domain.model.Cart;
import com.rafaga.backend.cart.domain.model.CartStatus;
import com.rafaga.backend.cart.domain.model.OwnerType;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

class JpaCartStoreTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void findAllBuildsPredicatesForAllFiltersAndMinimalTenantOnly() {
        CartRepository repo = mock(CartRepository.class);
        when(repo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());
        JpaCartStore store = new JpaCartStore(repo);

        UUID customerId = UUID.randomUUID();
        store.findAll("tenant-1", CartStatus.ACTIVE, OwnerType.CUSTOMER, customerId, PageRequest.of(0, 20));
        store.findAll("tenant-1", null, null, null, PageRequest.of(0, 20));

        ArgumentCaptor<Specification<Cart>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(repo, org.mockito.Mockito.times(2)).findAll(captor.capture(), any(Pageable.class));

        Root<Cart> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path path = mock(Path.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        // Full filters
        assertThat(captor.getAllValues().get(0).toPredicate(root, query, cb)).isSameAs(predicate);
        verify(cb).equal(path, CartStatus.ACTIVE);
        verify(cb).equal(path, OwnerType.CUSTOMER);
        verify(cb).equal(path, customerId);

        // Tenant-only filters
        assertThat(captor.getAllValues().get(1).toPredicate(root, query, cb)).isSameAs(predicate);
    }
}
