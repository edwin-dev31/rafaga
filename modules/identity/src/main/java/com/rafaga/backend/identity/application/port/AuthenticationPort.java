package com.rafaga.backend.identity.application.port;

import com.rafaga.backend.identity.domain.model.UserRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;

public interface AuthenticationPort {
    AuthenticationTokens login(String username, String password);

    default AuthenticationTokens refresh(String refreshToken) {
        throw new UnsupportedOperationException("Refresh is not implemented");
    }

    default void logout(String refreshToken) {
        throw new UnsupportedOperationException("Logout is not implemented");
    }

    TokenValidationResult validateToken(String token);

    IdentityProfile getUserInfo(String accessToken);

    IdentityProfile syncUserFromKeycloak(String accessToken);

    IdentityProfile registerUser(String tenantId, UserRegistration registration);

    default IdentityProfile registerUser(String tenantId, UserRegistration registration, UserRole role) {
        return registerUser(tenantId, registration);
    }

    void updatePassword(String keycloakId, String newPassword, boolean temporary);

    default void setUserEnabled(String keycloakId, boolean enabled) {
        throw new UnsupportedOperationException("User activation toggle is not implemented");
    }

    default List<String> getUserRoles(String keycloakId) {
        return List.of();
    }

    default Map<String, List<String>> getUserRolesBatch(Collection<String> keycloakIds) {
        if (keycloakIds == null || keycloakIds.isEmpty()) {
            return Map.of();
        }
        Map<String, List<String>> result = new java.util.LinkedHashMap<>();
        for (String keycloakId : keycloakIds) {
            result.put(keycloakId, getUserRoles(keycloakId));
        }
        return result;
    }

    default java.util.Optional<IdentityUserSummary> findUserByEmail(String email) {
        return java.util.Optional.empty();
    }

    default List<RoleUserSummary> listUsersByRole(UserRole role) {
        return List.of();
    }

    default void revokeUserSessions(String keycloakId) {
        // Optional session revocation hook
    }

    default void updateUserProfile(String keycloakId, String firstName, String lastName, String email) {
        // Optional profile synchronization hook
    }
}
