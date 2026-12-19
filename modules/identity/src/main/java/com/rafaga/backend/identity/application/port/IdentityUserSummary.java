package com.rafaga.backend.identity.application.port;

public record IdentityUserSummary(
        String keycloakId,
        String username,
        String firstName,
        String lastName,
        String email,
        boolean enabled,
        String tenantId) {
    public IdentityUserSummary(
            String keycloakId,
            String username,
            String firstName,
            String lastName,
            String email,
            boolean enabled) {
        this(keycloakId, username, firstName, lastName, email, enabled, null);
    }
}
