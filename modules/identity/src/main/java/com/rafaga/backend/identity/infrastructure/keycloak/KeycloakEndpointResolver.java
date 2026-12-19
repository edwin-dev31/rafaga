package com.rafaga.backend.identity.infrastructure.keycloak;

final class KeycloakEndpointResolver {
    private final KeycloakProperties properties;

    KeycloakEndpointResolver(KeycloakProperties properties) {
        this.properties = properties;
    }

    String clientId() {
        return required(properties.getClientId(), "clientId");
    }

    String clientSecret() {
        return required(properties.getClientSecret(), "clientSecret");
    }

    String adminClientId() {
        return required(properties.getAdminClientId(), "adminClientId");
    }

    String adminClientSecret() {
        return required(properties.getAdminClientSecret(), "adminClientSecret");
    }

    String tokenUri() {
        return issuerUri() + "/protocol/openid-connect/token";
    }

    String logoutUri() {
        return issuerUri() + "/protocol/openid-connect/logout";
    }

    String adminRealmUri() {
        String issuer = issuerUri();
        String adminBase = properties.getAdminBaseUrl();
        if (adminBase != null && !adminBase.isBlank()) {
            String normalizedBase = stripTrailingSlashes(adminBase.trim());
            if (normalizedBase.contains("/admin/realms/")) {
                return normalizedBase;
            }
            int realmsIndex = issuer.indexOf("/realms/");
            String realmName = realmsIndex >= 0 ? issuer.substring(realmsIndex + "/realms/".length()) : "";
            return normalizedBase + "/admin/realms/" + realmName;
        }
        return issuer.replace("/realms/", "/admin/realms/");
    }

    String adminUsersUri() {
        return adminRealmUri() + "/users";
    }

    String adminUserUri(String keycloakId) {
        return adminUsersUri() + "/" + keycloakId;
    }

    String adminUserLogoutUri(String keycloakId) {
        return adminUserUri(keycloakId) + "/logout";
    }

    String adminResetPasswordUri(String keycloakId) {
        return adminUserUri(keycloakId) + "/reset-password";
    }

    String adminRoleUri(String keycloakId) {
        return adminUserUri(keycloakId) + "/role-mappings/realm";
    }

    String realmRoleUri(String role) {
        return adminRealmUri() + "/roles/" + role;
    }

    String realmRoleUsersUri(String role) {
        return realmRoleUri(role) + "/users";
    }

    private String issuerUri() {
        return stripTrailingSlashes(required(properties.getIssuerUri(), "issuerUri"));
    }

    private static String stripTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static String required(String value, String propertyName) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Keycloak " + propertyName + " must be configured");
        }
        return value;
    }
}
