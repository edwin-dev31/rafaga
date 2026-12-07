package com.rafaga.backend.identity.application.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.CrossTenantAccessException;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UnauthenticatedUserException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.domain.model.User;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class UserHelperCoverageTest {
    private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test
    void coversUserRolePolicyAndIdentityStoreDefaults() {
        assertThat(UserRolePolicy.normalizeRole(null)).isEqualTo("STORE_MANAGER");
        assertThat(UserRolePolicy.normalizeRole(" customer ")).isEqualTo("CUSTOMER");
        assertThat(UserRolePolicy.normalizeRoleList(List.of("store_manager", "STORE_MANAGER")))
                .containsExactly("STORE_MANAGER");
        assertThat(UserRolePolicy.isStoreAdminRole(null)).isFalse();
        assertThat(UserRolePolicy.isStoreAdminRole(List.of("STORE_MANAGER", "SUPER_ADMIN"))).isFalse();
        assertThat(UserRolePolicy.isStoreAdminRole(List.of("STORE_MANAGER"))).isTrue();
        assertThat(UserRolePolicy.safeRoles(null)).isEmpty();
        assertThat(UserRolePolicy.parseSubjectUuid("non-uuid-subject")).isNotNull();
        assertThat(UserRolePolicy.optionalCurrentTenantId()).isNull();

        assertThatThrownBy(() -> UserRolePolicy.normalizeExplicitRole(" "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserRolePolicy.normalizeExplicitRole("UNKNOWN"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> UserRolePolicy.normalizeRoleList(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(UserRolePolicy::currentJwt)
                .isInstanceOf(UnauthenticatedUserException.class);

        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject("sub-1")
                .claim("roles", List.of("STORE_MANAGER", "IGNORED"))
                .claim("realm_access", Map.of("roles", List.of("SUPER_ADMIN")))
                .build();
        assertThat(UserRolePolicy.rolesFromJwt(jwt)).containsExactly("STORE_MANAGER", "SUPER_ADMIN");

        IdentityStore defaultStore = new IdentityStore() {
            @Override public Optional<User> findUserById(String tenantId, UUID userId) { return Optional.empty(); }
            @Override public Optional<User> findUserByKeycloakId(String tenantId, String keycloakId) { return Optional.empty(); }
            @Override public User saveUser(User user) { return user; }
        };
        assertThat(defaultStore.findActiveKeycloakIds("tenant-1")).isEmpty();
    }

    @Test
    void coversSessionAuthenticatorErrorAndRefreshBranches() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        UserProfileSynchronizer sync = new UserProfileSynchronizer(store, null, null, Clock.fixed(NOW, ZoneOffset.UTC));
        UserSessionAuthenticator authenticator = new UserSessionAuthenticator(auth, sync);

        when(auth.login("u", "bad")).thenThrow(new InvalidCredentialsException());
        assertThatThrownBy(() -> authenticator.authenticateUser("u", "bad")).isInstanceOf(InvalidCredentialsException.class);

        when(auth.login("u", "down")).thenThrow(new IdentityProviderUnavailableException("down"));
        assertThatThrownBy(() -> authenticator.authenticateUser("u", "down"))
                .isInstanceOf(IdentityProviderUnavailableException.class);

        TenantContext.setCurrentTenantId("tenant-1");
        when(auth.refresh("tok-cross")).thenReturn(new AuthenticationTokens("acc", "ref", "Bearer", 300));
        when(auth.getUserInfo("acc")).thenReturn(new IdentityProfile("kc-1", "u", "u@test", "tenant-2"));
        assertThatThrownBy(() -> authenticator.refreshSession("tok-cross"))
                .isInstanceOf(CrossTenantAccessException.class);

        when(auth.refresh("tok-inv")).thenThrow(new InvalidCredentialsException());
        assertThatThrownBy(() -> authenticator.refreshSession("tok-inv")).isInstanceOf(InvalidCredentialsException.class);

        when(auth.refresh("tok-down")).thenThrow(new IdentityProviderUnavailableException("down"));
        assertThatThrownBy(() -> authenticator.refreshSession("tok-down"))
                .isInstanceOf(IdentityProviderUnavailableException.class);

        doThrow(new InvalidCredentialsException()).when(auth).logout("bad-ref");
        assertThatThrownBy(() -> authenticator.logoutSession("bad-ref")).isInstanceOf(InvalidCredentialsException.class);

        doThrow(new IdentityProviderUnavailableException("down")).when(auth).logout("down-ref");
        assertThatThrownBy(() -> authenticator.logoutSession("down-ref"))
                .isInstanceOf(IdentityProviderUnavailableException.class);
    }

    @Test
    void coversSelfServiceProfileValidationAndErrorBranches() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        UserProfileSynchronizer sync = new UserProfileSynchronizer(store, null, null, Clock.fixed(NOW, ZoneOffset.UTC));
        SelfServiceProfileHandler handler = new SelfServiceProfileHandler(auth, store, sync, Clock.fixed(NOW, ZoneOffset.UTC));

        Jwt platformJwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject("kc-owner")
                .claim("preferred_username", "owner")
                .claim("given_name", "Admin")
                .claim("family_name", "Owner")
                .claim("email", "owner@rafaga.app")
                .claim("tenant_id", "tenant-2")
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(platformJwt));

        assertThat(handler.getCurrentUser().username()).isEqualTo("owner");
        assertThat(handler.updateCurrentUserProfile("New", "Name", "new@rafaga.app").email())
                .isEqualTo("new@rafaga.app");
        assertThatThrownBy(() -> handler.updateCurrentUserProfile(" ", "Name", "a@b.c"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> handler.changeCurrentUserPassword(" ", "NewPass123!"))
                .isInstanceOf(PasswordPolicyViolationException.class);
        assertThatThrownBy(() -> handler.changeCurrentUserPassword("SamePass1!", "SamePass1!"))
                .isInstanceOf(PasswordPolicyViolationException.class);

        TenantContext.setCurrentTenantId("tenant-1");
        assertThatThrownBy(() -> handler.changeCurrentUserPassword("OldPass1!", "NewPass123!"))
                .isInstanceOf(CrossTenantAccessException.class);

        TenantContext.clear();
        when(auth.login("owner", "wrong")).thenThrow(new InvalidCredentialsException());
        assertThatThrownBy(() -> handler.changeCurrentUserPassword("wrong", "NewPass123!"))
                .isInstanceOf(InvalidCredentialsException.class);

        when(auth.login("owner", "ok")).thenReturn(new AuthenticationTokens("a", "r", "Bearer", 60));
        doThrow(new PasswordPolicyViolationException("weak")).when(auth).updatePassword("kc-owner", "weak", false);
        assertThatThrownBy(() -> handler.changeCurrentUserPassword("ok", "weak"))
                .isInstanceOf(PasswordPolicyViolationException.class);

        doThrow(new IdentityProviderUnavailableException("down")).when(auth).updatePassword("kc-owner", "down", false);
        assertThatThrownBy(() -> handler.changeCurrentUserPassword("ok", "down"))
                .isInstanceOf(IdentityProviderUnavailableException.class);
    }
}
