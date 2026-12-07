package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

class SecurityConfigTest {
    @Test
    void mapsKeycloakRealmRolesToSpringRoleAuthorities() {
        Jwt jwt = new Jwt(
                "token",
                Instant.now(),
                Instant.now().plusSeconds(300),
                Map.of("alg", "none"),
                Map.of("sub", "user-1", "realm_access",
                        Map.of("roles", List.of("SUPER_ADMIN", "STORE_MANAGER"))));
        JwtAuthenticationConverter converter = new SecurityConfig().jwtAuthenticationConverter();

        assertThat(converter.convert(jwt).getAuthorities())
                .extracting("authority")
                .contains("ROLE_SUPER_ADMIN", "ROLE_STORE_MANAGER");
    }

    @Test
    void allowsOnlyInternalAddressesForUnauthenticatedActuatorHealth() {
        assertThat(SecurityConfig.isInternalNetworkAddress("127.0.0.1")).isTrue();
        assertThat(SecurityConfig.isInternalNetworkAddress("::1")).isTrue();
        assertThat(SecurityConfig.isInternalNetworkAddress("10.0.0.5")).isTrue();
        assertThat(SecurityConfig.isInternalNetworkAddress("172.18.0.2")).isTrue();
        assertThat(SecurityConfig.isInternalNetworkAddress("192.168.1.10")).isTrue();
        assertThat(SecurityConfig.isInternalNetworkAddress("fd00::1")).isTrue();

        assertThat(SecurityConfig.isInternalNetworkAddress("203.0.113.10")).isFalse();
        assertThat(SecurityConfig.isInternalNetworkAddress("2001:db8::1")).isFalse();
        assertThat(SecurityConfig.isInternalNetworkAddress("")).isFalse();
        assertThat(SecurityConfig.isInternalNetworkAddress("localhost")).isFalse();
        assertThat(SecurityConfig.isInternalNetworkAddress(null)).isFalse();
    }
}
