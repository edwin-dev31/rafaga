package com.rafaga.backend.catalog.infrastructure.persistence;

import com.rafaga.backend.catalog.domain.model.Product;
import com.rafaga.backend.catalog.domain.model.ProductStatus;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ProductRepository extends JpaRepository<Product, UUID>, JpaSpecificationExecutor<Product> {
    Optional<Product> findByIdAndTenantId(UUID id, String tenantId);
    Optional<Product> findBySkuAndTenantId(String sku, String tenantId);
    Optional<Product> findBySlugAndTenantId(String slug, String tenantId);
    long countByTenantId(String tenantId);
    Page<Product> findAllByTenantId(String tenantId, Pageable pageable);
    Page<Product> findAllByTenantIdAndStatus(String tenantId, ProductStatus status, Pageable pageable);
    @EntityGraph(attributePaths = {"categories", "variants"})
    Optional<Product> findByIdAndTenantIdAndStatus(UUID id, String tenantId, ProductStatus status);
    @EntityGraph(attributePaths = {"categories", "variants"})
    Optional<Product> findBySlugAndTenantIdAndStatus(String slug, String tenantId, ProductStatus status);
    boolean existsByTenantIdAndCategories_Id(String tenantId, UUID categoryId);

    @Query("""
            SELECT p FROM Product p
            WHERE p.tenantId = :tenantId
              AND p.status = :status
              AND p.featured = true
            ORDER BY CASE WHEN p.featuredOrder IS NULL THEN 1 ELSE 0 END ASC,
                     p.featuredOrder ASC,
                     p.updatedAt DESC
            """)
    List<Product> findFeaturedOrdered(
            @Param("tenantId") String tenantId,
            @Param("status") ProductStatus status,
            Pageable pageable);
}
