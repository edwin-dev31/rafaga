package com.rafaga.backend.identity.infrastructure.keycloak;

import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityUserSummary;
import com.rafaga.backend.identity.application.port.RoleUserSummary;
import com.rafaga.backend.identity.application.port.TokenValidationResult;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.domain.model.UserRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

@Component
public class KeycloakAdapter implements AuthenticationPort {
    private final KeycloakOidcClient oidcClient;
    private final KeycloakRoleClient roleClient;
    private final KeycloakAdminUserClient adminUserClient;

    public KeycloakAdapter(
            KeycloakProperties properties,
            ObjectProvider<JwtDecoder> jwtDecoderProvider,
            @Qualifier("keycloakRestClient") RestClient restClient) {
        KeycloakEndpointResolver endpoints = new KeycloakEndpointResolver(properties);
        this.oidcClient = new KeycloakOidcClient(endpoints, jwtDecoderProvider, restClient);
        this.roleClient = new KeycloakRoleClient(endpoints, oidcClient, restClient);
        this.adminUserClient = new KeycloakAdminUserClient(endpoints, oidcClient, roleClient, restClient);
    }

    @Override
    public AuthenticationTokens login(String username, String password) {
        return oidcClient.login(username, password);
    }

    @Override
    public AuthenticationTokens refresh(String refreshToken) {
        return oidcClient.refresh(refreshToken);
    }

    @Override
    public void logout(String refreshToken) {
        oidcClient.logout(refreshToken);
    }

    @Override
    public TokenValidationResult validateToken(String token) {
        return oidcClient.validateToken(token);
    }

    @Override
    public IdentityProfile getUserInfo(String accessToken) {
        return oidcClient.getUserInfo(accessToken);
    }

    @Override
    public IdentityProfile syncUserFromKeycloak(String accessToken) {
        return oidcClient.getUserInfo(accessToken);
    }

    @Override
    public IdentityProfile registerUser(String tenantId, UserRegistration registration) {
        return adminUserClient.registerUser(tenantId, registration, UserRole.defaultRole());
    }

    @Override
    public IdentityProfile registerUser(String tenantId, UserRegistration registration, UserRole role) {
        return adminUserClient.registerUser(tenantId, registration, role);
    }

    @Override
    public void setUserEnabled(String keycloakId, boolean enabled) {
        adminUserClient.setUserEnabled(keycloakId, enabled);
    }

    @Override
    public void updatePassword(String keycloakId, String newPassword, boolean temporary) {
        adminUserClient.updatePassword(keycloakId, newPassword, temporary);
    }

    @Override
    public Optional<IdentityUserSummary> findUserByEmail(String email) {
        return adminUserClient.findUserByEmail(email);
    }

    @Override
    public void revokeUserSessions(String keycloakId) {
        adminUserClient.revokeUserSessions(keycloakId);
    }

    @Override
    public void updateUserProfile(String keycloakId, String firstName, String lastName, String email) {
        adminUserClient.updateUserProfile(keycloakId, firstName, lastName, email);
    }

    @Override
    public List<String> getUserRoles(String keycloakId) {
        return roleClient.getUserRoles(keycloakId);
    }

    @Override
    public Map<String, List<String>> getUserRolesBatch(Collection<String> keycloakIds) {
        return roleClient.getUserRolesBatch(keycloakIds);
    }

    @Override
    public List<RoleUserSummary> listUsersByRole(UserRole role) {
        return roleClient.listUsersByRole(role);
    }
}
