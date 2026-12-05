package com.rafaga.backend.identity.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class TrustedForwardedHeaderFilterTest {
    @Test
    void stripsForwardedHeadersFromAnUntrustedCaller() throws Exception {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("10.0.0.0/8"));
        TrustedForwardedHeaderFilter filter = new TrustedForwardedHeaderFilter(properties);
        MockHttpServletRequest request = request("198.51.100.9");
        request.addHeader("Forwarded", "host=other.example.test;proto=https");
        request.addHeader("X-Forwarded-For", "203.0.113.20");
        request.addHeader("X-Forwarded-Host", "other.example.test");

        HttpServletRequest passed = filter(filter, request);

        assertThat(passed.getServerName()).isEqualTo("backend.internal.test");
        assertThat(passed.getRemoteAddr()).isEqualTo("198.51.100.9");
        assertThat(passed.getHeader("Forwarded")).isNull();
        assertThat(passed.getHeader("X-Forwarded-For")).isNull();
        assertThat(passed.getHeader("X-Forwarded-Host")).isNull();
    }

    @Test
    void acceptsXForwardedContextOnlyFromATrustedGatewayRange() throws Exception {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("10.0.0.0/8"));
        TrustedForwardedHeaderFilter filter = new TrustedForwardedHeaderFilter(properties);
        MockHttpServletRequest request = request("10.12.0.4");
        request.addHeader("Forwarded", "host=malicious.example.test;proto=http");
        request.addHeader("X-Forwarded-For", "203.0.113.20");
        request.addHeader("X-Forwarded-Host", "shop.example.test");
        request.addHeader("X-Forwarded-Proto", "https");

        HttpServletRequest passed = filter(filter, request);

        assertThat(passed.getServerName()).isEqualTo("shop.example.test");
        assertThat(passed.getRemoteAddr()).isEqualTo("203.0.113.20");
        assertThat(passed.getScheme()).isEqualTo("https");
        assertThat(passed.getHeader("Forwarded")).isNull();
        assertThat(passed.getHeader("X-Forwarded-For")).isNull();
    }

    @Test
    void resolvesRealClientIpRightToLeftAcrossMultipleTrustedProxies() throws Exception {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("10.0.0.0/8", "172.16.0.0/12", "173.245.48.0/20"));
        TrustedForwardedHeaderFilter filter = new TrustedForwardedHeaderFilter(properties);
        MockHttpServletRequest request = request("172.18.0.5");
        // Chain: client -> Cloudflare -> Coolify Traefik -> Gateway Traefik -> Spring Boot
        request.addHeader("X-Forwarded-For", "198.51.100.42, 173.245.48.10, 10.0.1.9");
        request.addHeader("X-Forwarded-Host", "store.example.test");
        request.addHeader("X-Forwarded-Proto", "https");

        HttpServletRequest passed = filter(filter, request);

        assertThat(passed.getRemoteAddr()).isEqualTo("198.51.100.42");
        assertThat(passed.getServerName()).isEqualTo("store.example.test");
        assertThat(passed.getScheme()).isEqualTo("https");
    }

    @Test
    void cannotSpoofClientIpByPrependingFakeXForwardedForEntry() throws Exception {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("10.0.0.0/8", "173.245.48.0/20"));
        TrustedForwardedHeaderFilter filter = new TrustedForwardedHeaderFilter(properties);
        MockHttpServletRequest request = request("10.1.2.3");
        // Attacker sent "X-Forwarded-For: 1.2.3.4", Cloudflare appended real IP "203.0.113.77",
        // and Traefik appended Cloudflare edge IP "173.245.48.12".
        request.addHeader("X-Forwarded-For", "1.2.3.4, 203.0.113.77, 173.245.48.12");

        HttpServletRequest passed = filter(filter, request);

        assertThat(passed.getRemoteAddr()).isEqualTo("203.0.113.77");
        assertThat(passed.getHeader("X-Forwarded-For")).isNull();
    }

    @Test
    void resolvesIpv6ClientAddressesThroughIpv6AndIpv4TrustedProxies() throws Exception {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("10.0.0.0/8", "2400:cb00::/32"));
        TrustedForwardedHeaderFilter filter = new TrustedForwardedHeaderFilter(properties);
        MockHttpServletRequest request = request("10.0.0.8");
        request.addHeader("X-Forwarded-For", "1.1.1.1, 2001:db8::cafe, 2400:cb00::1");

        HttpServletRequest passed = filter(filter, request);

        assertThat(passed.getRemoteAddr()).isEqualTo("2001:db8:0:0:0:0:0:cafe");
    }

    @Test
    void failsFastAtInitializationWhenConfiguredCidrIsInvalid() {
        TrustedProxyProperties properties = new TrustedProxyProperties();
        properties.setCidrs(List.of("not-a-cidr"));

        assertThatThrownBy(() -> new TrustedForwardedHeaderFilter(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("CIDR");
    }

    private MockHttpServletRequest request(String remoteAddress) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/storefront/products");
        request.setServerName("backend.internal.test");
        request.setRemoteAddr(remoteAddress);
        return request;
    }

    private HttpServletRequest filter(TrustedForwardedHeaderFilter filter, MockHttpServletRequest request)
            throws Exception {
        AtomicReference<HttpServletRequest> captured = new AtomicReference<>();
        filter.doFilter(request, new MockHttpServletResponse(), (passedRequest, ignoredResponse) ->
                captured.set((HttpServletRequest) passedRequest));
        return captured.get();
    }
}
