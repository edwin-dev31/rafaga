package com.rafaga.backend.catalog.application.service.storefront;

import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dedicated Spring-managed cache boundary for storefront product listing pages.
 * Keeping @Cacheable on a separate bean avoids self-invocation bypass when
 * StorefrontCatalogService overloads delegate to each other.
 */
@Component
public class StorefrontProductListCache {

    static final String CACHE_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId()"
                    + " + ':' + (#p0 == null ? '' : #p0.trim().toLowerCase())"
                    + " + ':' + (#p1 == null ? '' : #p1.toString())"
                    + " + ':' + (#p2 == null ? '' : #p2.trim().toLowerCase())"
                    + " + ':' + #p3.getPageNumber()"
                    + " + ':' + #p3.getPageSize()"
                    + " + ':' + #p3.getSort().toString()";

    @Cacheable(cacheNames = "storefront-product-lists", key = CACHE_KEY, sync = true)
    @Transactional(readOnly = true)
    public CachedProductPage getOrLoad(
            String query,
            UUID categoryId,
            String categorySlug,
            Pageable pageable,
            Supplier<CachedProductPage> loader) {
        return loader.get();
    }
}
