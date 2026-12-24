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
        when(productRepo.findFeaturedOrdered(
                "tenant-1", com.rafaga.backend.catalog.domain.model.ProductStatus.ACTIVE, PageRequest.of(0, 3)))
                .thenReturn(java.util.List.of(product));
        when(productRepo.findBySlugAndTenantId("blazer", "tenant-1")).thenReturn(java.util.Optional.of(product));
        when(productRepo.findBySlugAndTenantIdAndStatus(
                "blazer", "tenant-1", com.rafaga.backend.catalog.domain.model.ProductStatus.ACTIVE))
                .thenReturn(java.util.Optional.of(product));

        JpaCatalogStore store = new JpaCatalogStore(productRepo, categoryRepo);
        assertThat(store.findFeaturedActiveProducts("tenant-1", 3)).containsExactly(product);
        assertThat(store.findProductBySlug("blazer", "tenant-1")).contains(product);
        assertThat(store.findActiveProductBySlug("blazer", "tenant-1")).contains(product);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchAppliesPriceRangeOnSaleAndAttributeFilters() {
        ProductRepository productRepo = mock(ProductRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        when(productRepo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        JpaCatalogStore store = new JpaCatalogStore(productRepo, categoryRepo);
        ProductSearchFilter filter = new ProductSearchFilter(
                null,
                com.rafaga.backend.catalog.domain.model.ProductStatus.ACTIVE,
                null,
                null,
                null,
                new java.math.BigDecimal("100000"),
                new java.math.BigDecimal("300000"),
                "talla",
                "M",
                Boolean.TRUE);
        store.searchProducts("tenant-1", filter, PageRequest.of(0, 10));

        ArgumentCaptor<Specification<Product>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(productRepo).findAll(captor.capture(), any(Pageable.class));

        Root<Product> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path path = mock(Path.class);
        jakarta.persistence.criteria.Join variantJoin = mock(jakarta.persistence.criteria.Join.class);
        jakarta.persistence.criteria.MapJoin attrJoin = mock(jakarta.persistence.criteria.MapJoin.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(root.join("variants")).thenReturn(variantJoin);
        when(variantJoin.joinMap("attributes")).thenReturn(attrJoin);
        when(attrJoin.key()).thenReturn(path);
        when(attrJoin.value()).thenReturn(path);
        when(cb.lower(any())).thenReturn(path);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(cb.greaterThanOrEqualTo(any(), any(java.math.BigDecimal.class))).thenReturn(predicate);
        when(cb.lessThanOrEqualTo(any(), any(java.math.BigDecimal.class))).thenReturn(predicate);
        when(cb.isNotNull(any())).thenReturn(predicate);
        when(cb.greaterThan(any(jakarta.persistence.criteria.Expression.class), any(jakarta.persistence.criteria.Expression.class))).thenReturn(predicate);
        when(cb.and(any(Predicate.class), any(Predicate.class))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        assertThat(captor.getValue().toPredicate(root, query, cb)).isSameAs(predicate);
        verify(query).distinct(true);
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void searchSupportsCommaSeparatedMultiValueAttributeFilter() {
        ProductRepository productRepo = mock(ProductRepository.class);
        CategoryRepository categoryRepo = mock(CategoryRepository.class);
        when(productRepo.findAll(any(Specification.class), any(Pageable.class))).thenReturn(Page.empty());

        JpaCatalogStore store = new JpaCatalogStore(productRepo, categoryRepo);
        ProductSearchFilter filter = new ProductSearchFilter(
                null,
                com.rafaga.backend.catalog.domain.model.ProductStatus.ACTIVE,
                null,
                null,
                null,
                null,
                null,
                "talla",
                "S, M, L, m",
                null);
        store.searchProducts("tenant-1", filter, PageRequest.of(0, 10));

        ArgumentCaptor<Specification<Product>> captor = ArgumentCaptor.forClass(Specification.class);
        verify(productRepo).findAll(captor.capture(), any(Pageable.class));

        Root<Product> root = mock(Root.class);
        CriteriaQuery<?> query = mock(CriteriaQuery.class);
        CriteriaBuilder cb = mock(CriteriaBuilder.class);
        Path path = mock(Path.class);
        jakarta.persistence.criteria.Join variantJoin = mock(jakarta.persistence.criteria.Join.class);
        jakarta.persistence.criteria.MapJoin attrJoin = mock(jakarta.persistence.criteria.MapJoin.class);
        Predicate predicate = mock(Predicate.class);

        when(root.get(anyString())).thenReturn(path);
        when(root.join("variants")).thenReturn(variantJoin);
        when(variantJoin.joinMap("attributes")).thenReturn(attrJoin);
        when(attrJoin.key()).thenReturn(path);
        when(attrJoin.value()).thenReturn(path);
        when(cb.lower(any())).thenReturn(path);
        when(cb.equal(any(), any())).thenReturn(predicate);
        when(path.in(java.util.List.of("s", "m", "l"))).thenReturn(predicate);
        when(cb.and(any(Predicate[].class))).thenReturn(predicate);

        assertThat(captor.getValue().toPredicate(root, query, cb)).isSameAs(predicate);
        verify(path).in(java.util.List.of("s", "m", "l"));
        verify(query).distinct(true);
    }
}
