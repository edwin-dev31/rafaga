package com.rafaga.backend.integration.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.integration.support.TenantIsolationTestBase;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end filter-chain integration tests verifying TrustedForwardedHeaderFilter,
 * TenantContextFilter, and RateLimitFilter working together.
 */
@TestPropertySource(properties = {
        "rafaga.web.trusted-proxy.cidrs=172.31.240.0/24,173.245.48.0/20,2400:cb00::/32",
        "rafaga.tenant.internal-header.enabled=false",
        "rafaga.rate-limit.enabled=true",
        "rafaga.rate-limit.window=1m",
        "rafaga.rate-limit.login-per-window=2",
        "rafaga.rate-limit.guest-cart-mutation-per-window=2"
})
class RateLimitProxyIntegrationTest extends TenantIsolationTestBase {
    private static final String TRUSTED_TRAEFIK_IP = "172.31.240.10";
    private static final String TRUSTED_CLOUDFLARE_V4 = "173.245.48.15";
    private static final String TRUSTED_CLOUDFLARE_V6 = "2400:cb00::10";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void spoofedXForwardedForCannotBypassGlobalAuthRateLimitAcrossStorefronts() throws Exception {
        String realClientIp = "203.0.113.41";

        // Attempt 1 on HOST_A with spoofed leftmost IP 1.1.1.1
        int firstStatus = performLogin(HOST_A, "1.1.1.1, " + realClientIp + ", " + TRUSTED_CLOUDFLARE_V4);
        assertThat(firstStatus).isNotEqualTo(429);

        // Attempt 2 on HOST_B with a different spoofed leftmost IP 2.2.2.2
        // Must share the same global counter as Attempt 1
        int secondStatus = performLogin(HOST_B, "2.2.2.2, " + realClientIp + ", " + TRUSTED_CLOUDFLARE_V4);
        assertThat(secondStatus).isNotEqualTo(429);

        // Attempt 3 with a third spoofed IP 3.3.3.3 must hit 429
        mockMvc.perform(post("/api/public/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(TRUSTED_TRAEFIK_IP);
                            request.setServerName("backend.internal.test");
                            return request;
                        })
                        .header("X-Forwarded-Host", HOST_A)
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-For", "3.3.3.3, " + realClientIp + ", " + TRUSTED_CLOUDFLARE_V4)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"test\",\"password\":\"bad\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void ipv6ClientsThroughTrustedCloudflareProxyAreRateLimitedAccurately() throws Exception {
        String realIpv6Client = "2001:db8::99";

        assertThat(performLogin(HOST_A, "9.9.9.9, " + realIpv6Client + ", " + TRUSTED_CLOUDFLARE_V6))
                .isNotEqualTo(429);
        assertThat(performLogin(HOST_B, "8.8.8.8, " + realIpv6Client + ", " + TRUSTED_CLOUDFLARE_V6))
                .isNotEqualTo(429);

        mockMvc.perform(post("/api/public/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(TRUSTED_TRAEFIK_IP);
                            request.setServerName("backend.internal.test");
                            return request;
                        })
                        .header("X-Forwarded-Host", HOST_A)
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-For", "7.7.7.7, " + realIpv6Client + ", " + TRUSTED_CLOUDFLARE_V6)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"test\",\"password\":\"bad\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }

    @Test
    void tenantScopedCartRateLimitIsIsolatedPerValidatedTenant() throws Exception {
        String realClientIp = "198.51.100.62";
        String body = "{\"productId\":\"" + UUID.randomUUID() + "\",\"quantity\":1}";

        assertThat(performGuestCartMutation(HOST_A, realClientIp, body)).isNotEqualTo(429);
        assertThat(performGuestCartMutation(HOST_A, realClientIp, body)).isNotEqualTo(429);

        // Third request on TENANT_A hits 429
        assertThat(performGuestCartMutation(HOST_A, realClientIp, body)).isEqualTo(429);

        // Same client IP on TENANT_B is not blocked by TENANT_A's counter
        assertThat(performGuestCartMutation(HOST_B, realClientIp, body)).isNotEqualTo(429);
    }

    private int performLogin(String host, String xForwardedFor) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/public/auth/login")
                        .with(request -> {
                            request.setRemoteAddr(TRUSTED_TRAEFIK_IP);
                            request.setServerName("backend.internal.test");
                            return request;
                        })
                        .header("X-Forwarded-Host", host)
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-For", xForwardedFor)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"test\",\"password\":\"bad\"}"))
                .andReturn();
        return result.getResponse().getStatus();
    }

    private int performGuestCartMutation(String host, String clientIp, String body) throws Exception {
        MvcResult result = mockMvc.perform(put("/api/storefront/carts/current/items")
                        .with(request -> {
                            request.setRemoteAddr(TRUSTED_TRAEFIK_IP);
                            request.setServerName("backend.internal.test");
                            return request;
                        })
                        .header("X-Forwarded-Host", host)
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-For", clientIp + ", " + TRUSTED_CLOUDFLARE_V4)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andReturn();
        return result.getResponse().getStatus();
    }
}
