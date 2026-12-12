package com.rafaga.backend.catalog.application.service.storefront;

import java.util.List;

/**
 * Redis-serializable page snapshot for public storefront product listings.
 * Uses mutable ArrayList instances so GenericJacksonJsonRedisSerializer can deserialize cleanly.
 */
public record CachedProductPage(
        List<StorefrontProductResponse> content,
        long totalElements) {
}
