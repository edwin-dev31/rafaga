package com.rafaga.backend.security;

import static org.mockito.Mockito.mock;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.identity.infrastructure.security.SecurityConfig;
import com.rafaga.backend.identity.infrastructure.web.CorsProperties;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@WebMvcTest
@ContextConfiguration(classes = {
    SecurityConfig.class,
    SecurityFilterChainPolicyTest.TestConfig.class,
    SecurityFilterChainPolicyTest.ProbeController.class
})
class SecurityFilterChainPolicyTest {
    @Autowired
    private MockMvc mockMvc;

    @Test
    void allowsInternalProbesForLivenessAndReadinessOnly() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness").with(req -> {
            req.setRemoteAddr("127.0.0.1");
            return req;
        })).andExpect(status().isOk());

        mockMvc.perform(get("/actuator/health/readiness").with(req -> {
            req.setRemoteAddr("10.0.0.12");
            return req;
        })).andExpect(status().isOk());

        // External IP must be rejected even for liveness/readiness
        mockMvc.perform(get("/actuator/health/readiness").with(req -> {
            req.setRemoteAddr("203.0.113.10");
            return req;
        })).andExpect(status().isUnauthorized());
    }

    @Test
    void requiresSuperAdminForRootActuatorHealthEvenFromInternalNetwork() throws Exception {
        mockMvc.perform(get("/actuator/health").with(req -> {
            req.setRemoteAddr("127.0.0.1");
            return req;
        })).andExpect(status().isUnauthorized());

        mockMvc.perform(get("/actuator/health")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))
                .andExpect(status().isOk());
    }

    @Test
    void deniesUnknownRoutesByDefault() throws Exception {
        mockMvc.perform(get("/unexpected-internal-debug"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/unexpected-internal-debug")
                .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void permitsExplicitlyAllowlistedPublicRoutes() throws Exception {
        mockMvc.perform(get("/favicon.ico"))
                .andExpect(status().isOk());
    }

    @Configuration(proxyBeanMethods = false)
    static class TestConfig {
        @Bean
        JwtDecoder jwtDecoder() {
            return mock(JwtDecoder.class);
        }

        @Bean
        CorsProperties corsProperties() {
            CorsProperties props = new CorsProperties();
            props.setAllowedOrigins(List.of("https://dashboard.rafaga.app"));
            return props;
        }
    }

    @RestController
    static class ProbeController {
        @GetMapping("/actuator/health/liveness")
        String liveness() {
            return "UP";
        }

        @GetMapping("/actuator/health/readiness")
        String readiness() {
            return "UP";
        }

        @GetMapping("/actuator/health")
        String health() {
            return "UP";
        }

        @GetMapping("/favicon.ico")
        String favicon() {
            return "ok";
        }

        @GetMapping("/unexpected-internal-debug")
        String unexpected() {
            return "secret";
        }
    }
}
