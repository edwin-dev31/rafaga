package com.rafaga.backend.tenant.application.port;

/**
 * Port implemented by the identity module to verify that a Keycloak subject belongs to an
 * active SUPER_ADMIN account before granting delegated tenant maintenance access.
 */
public interface SuperAdminIdentityVerifier {
    boolean isSuperAdminAccount(String keycloakId);
}
