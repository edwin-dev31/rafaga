package com.rafaga.backend.identity.application.port;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class AuthenticationPortDefaultMethodsTest {

    private final AuthenticationPort minimalPort = new AuthenticationPort() {
        @Override
        public AuthenticationTokens login(String username, String password) {
            return null;
        }

        @Override
        public TokenValidationResult validateToken(String token) {
            return TokenValidationResult.invalid();
        }

        @Override
        public IdentityProfile getUserInfo(String accessToken) {
            return null;
        }

        @Override
        public IdentityProfile syncUserFromKeycloak(String accessToken) {
            return null;
        }

        @Override
        public IdentityProfile registerUser(String tenantId, UserRegistration registration) {
            return new IdentityProfile("kc-1", registration.username(), registration.email(), tenantId);
        }

        @Override
        public void updatePassword(String keycloakId, String newPassword, boolean temporary) {
        }
    };

    @Test
    void defaultMethodsCoverFallbackAndBatchBehavior() {
        assertThatThrownBy(() -> minimalPort.refresh("rt")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> minimalPort.logout("rt")).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> minimalPort.setUserEnabled("kc-1", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> minimalPort.replaceUserRoles("kc-1", List.of("ADMIN")))
                .isInstanceOf(UnsupportedOperationException.class);

        UserRegistration reg = new UserRegistration("alice", "alice@acme.com", "Alice", "Smith", "Secret123!");
        IdentityProfile registered = minimalPort.registerUser("acme", reg, "ADMIN");
        assertThat(registered.username()).isEqualTo("alice");

        assertThat(minimalPort.getUserRoles("kc-1")).isEmpty();
        assertThat(minimalPort.getUserRolesBatch(null)).isEmpty();
        assertThat(minimalPort.getUserRolesBatch(List.of())).isEmpty();
        assertThat(minimalPort.getUserRolesBatch(List.of("kc-1", "kc-2")))
                .containsKeys("kc-1", "kc-2")
                .allSatisfy((k, v) -> assertThat(v).isEmpty());

        TokenValidationResult valid = new TokenValidationResult(true, "sub-1", java.time.Instant.now());
        assertThat(valid.valid()).isTrue();
        assertThat(valid.subject()).isEqualTo("sub-1");
        assertThat(TokenValidationResult.invalid().valid()).isFalse();
    }
}
