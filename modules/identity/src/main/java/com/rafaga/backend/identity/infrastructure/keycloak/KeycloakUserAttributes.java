package com.rafaga.backend.identity.infrastructure.keycloak;

import java.util.Collection;
import java.util.Map;

final class KeycloakUserAttributes {
    private KeycloakUserAttributes() {
    }

    static String extractTenantId(Object attributesObj) {
        if (!(attributesObj instanceof Map<?, ?> attributes)) {
            return null;
        }
        Object tenantAttr = attributes.get("tenant_id");
        if (tenantAttr instanceof Collection<?> values) {
            for (Object value : values) {
                String candidate = stringOrNull(value);
                if (candidate != null && !candidate.isBlank()) {
                    return candidate;
                }
            }
        } else {
            String candidate = stringOrNull(tenantAttr);
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }

    static String stringOrNull(Object value) {
        return value != null ? String.valueOf(value) : null;
    }
}
