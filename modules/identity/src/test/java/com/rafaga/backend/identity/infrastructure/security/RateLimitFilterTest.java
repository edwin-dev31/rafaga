package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;

import com.rafaga.backend.common.application.tenant.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

@ExtendWith(MockitoExtension.class)
class RateLimitFilterTest {
    @Mock
    private ObjectProvider<StringRedisTemplate> redisTemplateProvider;

    private RateLimitProperties properties;
    private RateLimitFilter filter;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplateProvider.getIfAvailable()).thenReturn(null);
        properties = new RateLimitProperties();
        properties.setWindow(java.time.Duration.ofMinutes(1));
        properties.setLoginPerWindow(4);
        properties.setTokenRefreshPerWindow(4);
        properties.setLogoutPerWindow(4);
        properties.setPasswordChangePerWindow(4);
        properties.setRegistrationPerWindow(4);
        properties.setMediaUploadPerWindow(4);
        properties.setMediaConfirmationPerWindow(4);
        properties.setGuestCartMutationPerWindow(4);
        properties.setCheckoutPerWindow(4);
        properties.setOrderCreationPerWindow(4);
        RateLimitService service = new RateLimitService(properties, redisTemplateProvider,
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));
        filter = new RateLimitFilter(properties, service);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void rejectsLoginAfterTheStricterRedisFallbackLimit() throws Exception {
        assertThat(send("POST", "/api/public/auth/login", "198.51.100.10").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/login", "198.51.100.10").getStatus()).isEqualTo(200);

        MockHttpServletResponse rejected = send("POST", "/api/public/auth/login", "198.51.100.10");

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getHeader("Retry-After")).isEqualTo("60");
        assertThat(rejected.getContentAsString()).contains("RATE_LIMITED");
    }

    @Test
    void authRateLimitsAreGlobalAcrossDifferentStorefronts() throws Exception {
        String ip = "198.51.100.77";
        assertThat(sendToHost("POST", "/api/public/auth/login", "store-a.example.test", ip).getStatus())
                .isEqualTo(200);
        assertThat(sendToHost("POST", "/api/public/auth/login", "store-b.example.test", ip).getStatus())
                .isEqualTo(200);

        // Third login attempt on a third storefront still hits the global IP limit
        MockHttpServletResponse rejected =
                sendToHost("POST", "/api/public/auth/login", "store-c.example.test", ip);
        assertThat(rejected.getStatus()).isEqualTo(429);
    }

    @Test
    void tenantOperationsIsolateLimitsByValidatedTenantId() throws Exception {
        String ip = "198.51.100.88";
        TenantContext.setCurrentTenantId("tenant-a");
        assertThat(sendToHost("POST", "/api/storefront/carts/current/checkout", "a.example.test", ip).getStatus())
                .isEqualTo(200);
        assertThat(sendToHost("POST", "/api/storefront/carts/current/checkout", "a.example.test", ip).getStatus())
                .isEqualTo(200);
        assertThat(sendToHost("POST", "/api/storefront/carts/current/checkout", "a.example.test", ip).getStatus())
                .isEqualTo(429);

        // Same IP on a different validated tenant gets its own quota
        TenantContext.setCurrentTenantId("tenant-b");
        assertThat(sendToHost("POST", "/api/storefront/carts/current/checkout", "b.example.test", ip).getStatus())
                .isEqualTo(200);
    }

    @Test
    void keepsTokenRefreshAndLogoutRateLimitsSeparateFromLogin() throws Exception {
        String ip = "198.51.100.20";
        assertThat(send("POST", "/api/public/auth/refresh", ip).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/refresh", ip).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/refresh", ip).getStatus()).isEqualTo(429);

        // Exhausting token refresh must not block login or logout from the same IP
        assertThat(send("POST", "/api/public/auth/login", ip).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/logout", ip).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/logout", ip).getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/logout", ip).getStatus()).isEqualTo(429);
    }

    @Test
    void keepsRateLimitsSeparateForDifferentClientAddresses() throws Exception {
        assertThat(send("POST", "/api/public/auth/register", "198.51.100.11").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/public/auth/register", "198.51.100.12").getStatus()).isEqualTo(200);
    }

    @Test
    void limitsEachExpensiveRouteType() throws Exception {
        assertThat(send("POST", "/api/media/upload/batch", "198.51.100.13").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/media/upload/batch/confirm", "198.51.100.13").getStatus()).isEqualTo(200);
        assertThat(send("PUT", "/api/storefront/carts/current/items", "198.51.100.13").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/storefront/carts/current/checkout", "198.51.100.13").getStatus()).isEqualTo(200);
        assertThat(send("POST", "/api/orders", "198.51.100.13").getStatus()).isEqualTo(200);
    }

    @Test
    void rejectsPasswordChangeAfterExceedingRateLimit() throws Exception {
        assertThat(send("PUT", "/api/users/me/password", "198.51.100.15").getStatus()).isEqualTo(200);
        assertThat(send("PUT", "/api/users/me/password", "198.51.100.15").getStatus()).isEqualTo(200);

        MockHttpServletResponse rejected = send("PUT", "/api/users/me/password", "198.51.100.15");

        assertThat(rejected.getStatus()).isEqualTo(429);
        assertThat(rejected.getContentAsString()).contains("RATE_LIMITED");
    }

    @Test
    void doesNotLimitUnmatchedReadRoutes() throws Exception {
        for (int request = 0; request < 10; request++) {
            assertThat(send("GET", "/api/storefront/products", "198.51.100.14").getStatus()).isEqualTo(200);
        }
    }

    @Test
    void rotatingGuestCookiesFromSameIpCannotBypassCheckoutRateLimit() throws Exception {
        String ip = "198.51.100.30";
        assertThat(sendWithGuestCookie("POST", "/api/storefront/carts/current/checkout", ip, "cookie-1").getStatus())
                .isEqualTo(200);
        assertThat(sendWithGuestCookie("POST", "/api/storefront/carts/current/checkout", ip, "cookie-2").getStatus())
                .isEqualTo(200);
        assertThat(sendWithGuestCookie("POST", "/api/storefront/carts/current/checkout", ip, "cookie-3").getStatus())
                .isEqualTo(429);
    }

    private MockHttpServletResponse send(String method, String path, String remoteAddress) throws Exception {
        return sendToHost(method, path, "shop.example.test", remoteAddress, null);
    }

    private MockHttpServletResponse sendToHost(String method, String path, String host, String remoteAddress)
            throws Exception {
        return sendToHost(method, path, host, remoteAddress, null);
    }

    private MockHttpServletResponse sendWithGuestCookie(String method, String path,
            String remoteAddress, String guestCookie) throws Exception {
        return sendToHost(method, path, "shop.example.test", remoteAddress, guestCookie);
    }

    private MockHttpServletResponse sendToHost(String method, String path, String host,
            String remoteAddress, String guestCookie) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        request.setServerName(host);
        request.setRemoteAddr(remoteAddress);
        if (guestCookie != null) {
            request.addHeader("Cookie", "rafaga_guest_session=" + guestCookie);
            request.setCookies(new jakarta.servlet.http.Cookie("rafaga_guest_session", guestCookie));
        }
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain());
        return response;
    }
}
