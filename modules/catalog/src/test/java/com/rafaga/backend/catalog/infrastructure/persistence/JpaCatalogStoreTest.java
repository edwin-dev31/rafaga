package com.rafaga.backend.catalog.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.port.ProductSearchFilter;
import com.rafaga.backend.catalog.domain.model.Product;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

class JpaCatalogStoreTest {

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchHandlesEmptyAndNonEmptyProductIdsFilter() {
        ProductRepository productRepo = mock(ProductRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        when(productRepo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        JpaCatalogStore store = new JpaCatalogStore(productRepo, categoryRepo);
        UUID productId = UUID.randomUUID();

        store.searchProducts("tenant-1", new ProductSearchFilter(null, null, null, null, Set.of()), PageRequest.of(0, 10));
        store.searchProducts("tenant-1", new ProductSearchFilter(null, null, null, null, Set.of(productId)), PageRequest.of(0, 10));

        ArgumentCaptor<Specification<Product>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(productRepo, org.mockito.Mockito.times(2)).findAll(captor.capture(), any(Pageable.class));

        Root<Product> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path path = mock(Path.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(path.in(Set.of(productId))).thenReturn(predicate);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.disjunction()).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        // Empty productIds -> cb.disjunction()
        assertThat(captor.getAllValues().get(0).toPredicate(root, query, cb)).isSameAs(predicate);
        verify(cb).disjunction();

        // Non-empty productIds -> root.get("id").in(...)
        assertThat(captor.getAllValues().get(1).toPredicate(root, query, cb)).isSameAs(predicate);
        verify(path).in(Set.of(productId));
    }

    @Test
    void findFeaturedActiveProductsDelegatesWithLimit() {
        ProductRepository productRepo = mock(ProductRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        Product product = mock(Product.class);
        when(productRepo.findByTenantIdAndStatusAndFeaturedTrueOrderByUpdatedAtDesc(
                "tenant-1", com.rafaga.backend.catalog.domain.model.ProductStatus.ACTIVE, PageRequest.of(0, 3)))
                .thenReturn(java.util.List.of(product));

        JpaCatalogStore store = new JpaCatalogStore(productRepo, categoryRepo);
        assertThat(store.findFeaturedActiveProducts("tenant-1", 3)).containsExactly(product);
    }
}
