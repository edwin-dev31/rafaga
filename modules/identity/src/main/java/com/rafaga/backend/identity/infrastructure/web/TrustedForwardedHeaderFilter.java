package com.rafaga.backend.identity.infrastructure.web;

import com.rafaga.backend.common.application.CidrRange;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.ForwardedHeaderFilter;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Accepts X-Forwarded headers only from explicitly configured proxy networks.
 * Client IP is resolved right-to-left from X-Forwarded-For by skipping trusted
 * proxy CIDRs so callers cannot spoof their IP by prepending fake addresses.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class TrustedForwardedHeaderFilter extends OncePerRequestFilter {
    private static final Set<String> ALWAYS_STRIPPED_HEADERS = Set.of("forwarded", "x-forwarded-for");

    private final List<CidrRange> trustedCidrs;
    private final ForwardedHeaderFilter forwardedHeaderFilter = new ForwardedHeaderFilter(false);

    public TrustedForwardedHeaderFilter(TrustedProxyProperties properties) {
        this.trustedCidrs = compileCidrs(properties.getCidrs());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String directRemoteAddr = request.getRemoteAddr();
        if (!isTrustedProxy(directRemoteAddr)) {
            filterChain.doFilter(new ForwardedHeaderStrippingRequest(request, true, null), response);
            return;
        }
        String resolvedClientIp = resolveClientIp(request, directRemoteAddr);
        // Strip Forwarded and X-Forwarded-For before delegating to Spring's
        // ForwardedHeaderFilter so it resolves host/proto/port without overriding
        // remoteAddr with the leftmost (client-spoofable) X-Forwarded-For entry.
        HttpServletRequest wrapped = new ForwardedHeaderStrippingRequest(request, false, resolvedClientIp);
        forwardedHeaderFilter.doFilter(wrapped, response, filterChain);
    }

    private String resolveClientIp(HttpServletRequest request, String directRemoteAddr) {
        List<String> forwardedEntries = extractForwardedForEntries(request);
        for (int index = forwardedEntries.size() - 1; index >= 0; index--) {
            InetAddress candidate = CidrRange.parseIpLiteral(forwardedEntries.get(index));
            if (candidate == null) {
                break;
            }
            if (!isTrustedProxy(candidate)) {
                return candidate.getHostAddress();
            }
        }
        InetAddress fallback = CidrRange.parseIpLiteral(directRemoteAddr);
        return fallback != null ? fallback.getHostAddress() : directRemoteAddr;
    }

    private List<String> extractForwardedForEntries(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders("X-Forwarded-For");
        if (headers == null) {
            return List.of();
        }
        List<String> entries = new ArrayList<>();
        while (headers.hasMoreElements()) {
            String headerValue = headers.nextElement();
            if (headerValue == null || headerValue.isBlank()) {
                continue;
            }
            for (String part : headerValue.split(",")) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    entries.add(trimmed);
                }
            }
        }
        return entries;
    }

    private boolean isTrustedProxy(String remoteAddress) {
        InetAddress address = CidrRange.parseIpLiteral(remoteAddress);
        return address != null && isTrustedProxy(address);
    }

    private boolean isTrustedProxy(InetAddress address) {
        for (CidrRange range : trustedCidrs) {
            if (range.contains(address)) {
                return true;
            }
        }
        return false;
    }

    private static List<CidrRange> compileCidrs(List<String> rawCidrs) {
        if (rawCidrs == null || rawCidrs.isEmpty()) {
            return List.of();
        }
        List<CidrRange> compiled = new ArrayList<>(rawCidrs.size());
        for (String cidr : rawCidrs) {
            if (cidr != null && !cidr.isBlank()) {
                compiled.add(CidrRange.parse(cidr));
            }
        }
        return List.copyOf(compiled);
    }

    private static final class ForwardedHeaderStrippingRequest extends HttpServletRequestWrapper {
        private final boolean stripAllForwardedHeaders;
        private final String resolvedRemoteAddr;

        ForwardedHeaderStrippingRequest(
                HttpServletRequest request,
                boolean stripAllForwardedHeaders,
                String resolvedRemoteAddr) {
            super(request);
            this.stripAllForwardedHeaders = stripAllForwardedHeaders;
            this.resolvedRemoteAddr = resolvedRemoteAddr;
        }

        @Override
        public String getRemoteAddr() {
            return resolvedRemoteAddr != null ? resolvedRemoteAddr : super.getRemoteAddr();
        }

        @Override
        public String getRemoteHost() {
            return resolvedRemoteAddr != null ? resolvedRemoteAddr : super.getRemoteHost();
        }

        @Override
        public String getHeader(String name) {
            return isStripped(name) ? null : super.getHeader(name);
        }

        @Override
        public Enumeration<String> getHeaders(String name) {
            return isStripped(name) ? Collections.emptyEnumeration() : super.getHeaders(name);
        }

        @Override
        public Enumeration<String> getHeaderNames() {
            List<String> visibleNames = new ArrayList<>();
            Enumeration<String> names = super.getHeaderNames();
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                if (!isStripped(name)) {
                    visibleNames.add(name);
                }
            }
            return Collections.enumeration(visibleNames);
        }

        private boolean isStripped(String name) {
            if (name == null) {
                return false;
            }
            String normalized = name.toLowerCase(Locale.ROOT);
            return ALWAYS_STRIPPED_HEADERS.contains(normalized)
                    || (stripAllForwardedHeaders && normalized.startsWith("x-forwarded-"));
        }
    }
}
