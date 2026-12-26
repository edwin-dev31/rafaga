package com.rafaga.backend.identity.infrastructure.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.domain.model.UserRole;
import java.util.List;
import org.junit.jupiter.api.Test;

class KeycloakSuperAdminIdentityVerifierTest {

    @Test
    void returnsTrueOnlyForAccountsWithSuperAdminRole() {
        AuthenticationPort authPort = mock(AuthenticationPort.class);
        KeycloakSuperAdminIdentityVerifier verifier = new KeycloakSuperAdminIdentityVerifier(authPort);

        when(authPort.getUserRoles("sa-1")).thenReturn(List.of(UserRole.SUPER_ADMIN));
        when(authPort.getUserRoles("mgr-1")).thenReturn(List.of(UserRole.STORE_MANAGER));
        when(authPort.getUserRoles("boom")).thenThrow(new RuntimeException("Keycloak unreachable"));

        assertThat(verifier.isSuperAdminAccount("sa-1")).isTrue();
        assertThat(verifier.isSuperAdminAccount("mgr-1")).isFalse();
        assertThat(verifier.isSuperAdminAccount("boom")).isFalse();
        assertThat(verifier.isSuperAdminAccount("  ")).isFalse();
        assertThat(verifier.isSuperAdminAccount(null)).isFalse();
    }
}
