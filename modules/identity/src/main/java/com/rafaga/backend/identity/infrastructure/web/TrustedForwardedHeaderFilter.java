package com.rafaga.backend.identity.infrastructure.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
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
            InetAddress candidate = parseIpLiteral(forwardedEntries.get(index));
            if (candidate == null) {
                break;
            }
            if (!isTrustedProxy(candidate)) {
                return candidate.getHostAddress();
            }
        }
        InetAddress fallback = parseIpLiteral(directRemoteAddr);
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
        InetAddress address = parseIpLiteral(remoteAddress);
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

    public static boolean isValidCidr(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        try {
            CidrRange.parse(value);
            return true;
        } catch (IllegalStateException exception) {
            return false;
        }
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

    static InetAddress parseIpLiteral(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = raw.trim();
        if (candidate.isEmpty()) {
            return null;
        }
        if (candidate.startsWith("[")) {
            int closingBracket = candidate.indexOf(']');
            if (closingBracket <= 1) {
                return null;
            }
            candidate = candidate.substring(1, closingBracket);
        }
        if (!isIpv4LiteralSyntax(candidate) && !isIpv6LiteralSyntax(candidate)) {
            return null;
        }
        try {
            return InetAddress.getByName(candidate);
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    private static boolean isIpv4LiteralSyntax(String candidate) {
        String[] octets = candidate.split("\\.", -1);
        if (octets.length != 4) {
            return false;
        }
        for (String octet : octets) {
            if (octet.isEmpty() || octet.length() > 3) {
                return false;
            }
            for (int index = 0; index < octet.length(); index++) {
                char ch = octet.charAt(index);
                if (ch < '0' || ch > '9') {
                    return false;
                }
            }
            int value = Integer.parseInt(octet);
            if (value < 0 || value > 255) {
                return false;
            }
        }
        return true;
    }

    private static boolean isIpv6LiteralSyntax(String candidate) {
        int colons = 0;
        for (int index = 0; index < candidate.length(); index++) {
            char ch = candidate.charAt(index);
            boolean hex = (ch >= '0' && ch <= '9')
                    || (ch >= 'a' && ch <= 'f')
                    || (ch >= 'A' && ch <= 'F');
            if (ch == ':') {
                colons++;
            } else if (!hex && ch != '.') {
                return false;
            }
        }
        return colons >= 2;
    }

    private record CidrRange(byte[] networkBytes, int prefixLength) {
        static CidrRange parse(String value) {
            String[] parts = value.trim().split("/", -1);
            if (parts.length != 2) {
                throw new IllegalStateException("Trusted proxy CIDR must use address/prefix notation");
            }
            InetAddress network = parseIpLiteral(parts[0]);
            if (network == null) {
                throw new IllegalStateException("Trusted proxy CIDR address is invalid");
            }
            try {
                int prefixLength = Integer.parseInt(parts[1]);
                byte[] addressBytes = network.getAddress();
                int addressBits = addressBytes.length * Byte.SIZE;
                if (prefixLength < 0 || prefixLength > addressBits) {
                    throw new IllegalStateException("Trusted proxy CIDR has an invalid prefix length");
                }
                return new CidrRange(addressBytes, prefixLength);
            } catch (NumberFormatException exception) {
                throw new IllegalStateException("Trusted proxy CIDR has an invalid prefix length", exception);
            }
        }

        boolean contains(InetAddress candidate) {
            byte[] actual = candidate.getAddress();
            if (networkBytes.length != actual.length) {
                return false;
            }
            int completeBytes = prefixLength / Byte.SIZE;
            int remainingBits = prefixLength % Byte.SIZE;
            for (int index = 0; index < completeBytes; index++) {
                if (networkBytes[index] != actual[index]) {
                    return false;
                }
            }
            if (remainingBits == 0) {
                return true;
            }
            int mask = 0xFF << (Byte.SIZE - remainingBits);
            return (networkBytes[completeBytes] & mask) == (actual[completeBytes] & mask);
        }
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
