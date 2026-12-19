package com.rafaga.backend.identity.application.port;

public record RoleUserSummary(
        String keycloakId,
        String username,
        String email,
        boolean enabled,
        String tenantId) {
}
