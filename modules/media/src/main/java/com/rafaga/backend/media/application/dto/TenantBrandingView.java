package com.rafaga.backend.media.application.dto;

/**
 * Aggregated public branding payload for a tenant.
 * Wrapping both nullable assets in a non-null record ensures Spring Cache / Redis
 * caches empty branding states even when disableCachingNullValues() is enabled.
 */
public record TenantBrandingView(
    MediaAssetDto logo,
    MediaAssetDto banner
) {}
