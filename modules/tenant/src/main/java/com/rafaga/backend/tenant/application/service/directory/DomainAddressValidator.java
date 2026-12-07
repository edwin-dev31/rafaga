package com.rafaga.backend.tenant.application.service.directory;

import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.domain.model.TenantDomainView;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControl;
import java.net.URI;
import java.util.Locale;

public final class DomainAddressValidator {
    private DomainAddressValidator() {
    }

    public static String normalizeDomain(String rawDomain) {
        if (rawDomain == null || rawDomain.isBlank()) {
            throw new IllegalArgumentException("domain must not be blank");
        }
        String normalized = rawDomain.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("://") || normalized.contains("/") || normalized.contains("*") || normalized.contains(" ")) {
            throw new IllegalArgumentException("Invalid hostname: " + rawDomain);
        }
        return normalized;
    }

    public static void validateHttpsOrigin(String origin) {
        if (origin == null || origin.isBlank() || origin.contains("*")) {
            throw new IllegalArgumentException("frontendOrigin must be an explicit absolute HTTPS origin");
        }
        URI uri;
        try {
            uri = URI.create(origin.trim());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("frontendOrigin must be an explicit absolute HTTPS origin");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())
                || uri.getHost() == null
                || uri.getUserInfo() != null
                || (uri.getPath() != null && !uri.getPath().isEmpty())
                || uri.getQuery() != null
                || uri.getFragment() != null) {
            throw new IllegalArgumentException("frontendOrigin must be an explicit absolute HTTPS origin");
        }
    }

    public static TenantDomainView toView(TenantDomainControl domain, DeploymentTargetType targetType) {
        return new TenantDomainView(
                domain.getTenantId(),
                domain.getDomain(),
                domain.getStatus(),
                domain.getFrontendOrigin(),
                domain.getTargetId(),
                targetType,
                domain.getDirectoryVersion(),
                domain.getRequestedAt(),
                domain.getVerifiedAt(),
                domain.getActivatedAt(),
                domain.getSuspendedAt(),
                domain.getOperationState(),
                domain.getOperationUpdatedAt(),
                domain.getOwnershipVerificationName(),
                domain.getOwnershipVerificationValue(),
                domain.getLastFailureCode(),
                TenantDomainView.nextActionFor(domain.getStatus()));
    }
}
