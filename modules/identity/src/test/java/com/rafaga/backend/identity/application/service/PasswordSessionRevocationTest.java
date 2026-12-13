package com.rafaga.backend.identity.application.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.application.security.RegistrationTokenValidator;
import com.rafaga.backend.identity.domain.model.User;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class PasswordSessionRevocationTest {
    private static final Instant NOW = Instant.parse("2026-12-12T12:00:00Z");

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatedPasswordChangeRevokesUserSessions() {
        IdentityStore store = mock(IdentityStore.class);
        AuthenticationPort authPort = mock(AuthenticationPort.class);
        UserService userService = new UserService(authPort, store, mock(RegistrationTokenValidator.class));

        Jwt jwt = new Jwt(
                "token",
                NOW,
                NOW.plusSeconds(300),
                Map.of("alg", "RS256"),
                Map.of("sub", "kc-user-1", "preferred_username", "manager@store.com", "tenant_id", "tenant-a"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        TenantContext.setCurrentTenantId("tenant-a");

        userService.changeCurrentUserPassword("OldPass123!", "NewPass456!");

        verify(authPort).login("manager@store.com", "OldPass123!");
        verify(authPort).updatePassword("kc-user-1", "NewPass456!", false);
        verify(authPort).revokeUserSessions("kc-user-1");
    }

    @Test
    void authenticatedPasswordChangeSucceedsEvenWhenSessionRevocationFails() {
        IdentityStore store = mock(IdentityStore.class);
        AuthenticationPort authPort = mock(AuthenticationPort.class);
        UserService userService = new UserService(authPort, store, mock(RegistrationTokenValidator.class));

        Jwt jwt = new Jwt(
                "token",
                NOW,
                NOW.plusSeconds(300),
                Map.of("alg", "RS256"),
                Map.of("sub", "kc-user-1", "preferred_username", "manager@store.com", "tenant_id", "tenant-a"));
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt, List.of()));
        TenantContext.setCurrentTenantId("tenant-a");
        doThrow(new RuntimeException("Keycloak timeout")).when(authPort).revokeUserSessions("kc-user-1");

        assertThatCode(() -> userService.changeCurrentUserPassword("OldPass123!", "NewPass456!"))
                .doesNotThrowAnyException();
        verify(authPort).updatePassword("kc-user-1", "NewPass456!", false);
    }

    @Test
    void adminPasswordResetRevokesTargetUserSessions() {
        IdentityStore store = mock(IdentityStore.class);
        AuthenticationPort authPort = mock(AuthenticationPort.class);
        UserService userService = new UserService(authPort, store, mock(RegistrationTokenValidator.class));

        UUID userId = UUID.randomUUID();
        User user = mock(User.class);
        when(user.getKeycloakId()).thenReturn("kc-target-99");
        when(store.findUserById("tenant-a", userId)).thenReturn(Optional.of(user));

        userService.resetTenantUserPassword("tenant-a", userId, "TempPass789!", true);

        verify(authPort).updatePassword("kc-target-99", "TempPass789!", true);
        verify(authPort).revokeUserSessions("kc-target-99");
    }
}
