package com.rafaga.backend.identity.application.port;

public record IdentityUserSummary(
        String keycloakId,
        String username,
        String firstName,
        String lastName,
        String email,
        boolean enabled) {
}
