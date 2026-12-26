package com.rafaga.backend.identity.infrastructure.keycloak;

import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.tenant.application.port.SuperAdminIdentityVerifier;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class KeycloakSuperAdminIdentityVerifier implements SuperAdminIdentityVerifier {
    private final AuthenticationPort authenticationPort;

    public KeycloakSuperAdminIdentityVerifier(AuthenticationPort authenticationPort) {
        this.authenticationPort = authenticationPort;
    }

    @Override
    public boolean isSuperAdminAccount(String keycloakId) {
        if (keycloakId == null || keycloakId.isBlank()) {
            return false;
        }
        try {
            List<UserRole> roles = authenticationPort.getUserRoles(keycloakId.trim());
            return roles != null && roles.contains(UserRole.SUPER_ADMIN);
        } catch (RuntimeException ex) {
            return false;
        }
    }
}
