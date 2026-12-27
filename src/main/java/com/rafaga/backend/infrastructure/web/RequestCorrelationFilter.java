package com.rafaga.backend.infrastructure.web;

import com.rafaga.backend.infrastructure.alerts.OperationalAlertDispatcher;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Propagates a safe request correlation ID through JSON logs and the response, and notifies on 5xx failures. */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class RequestCorrelationFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-Correlation-ID";
    public static final String MDC_KEY = "correlationId";
    private static final Pattern UUID_SEGMENT = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern NUMERIC_SEGMENT = Pattern.compile("(?<=/)\\d+(?=/|$)");

    private final ObjectProvider<OperationalAlertDispatcher> alertDispatcherProvider;

    public RequestCorrelationFilter() {
        this(null);
    }

    @Autowired
    public RequestCorrelationFilter(ObjectProvider<OperationalAlertDispatcher> alertDispatcherProvider) {
        this.alertDispatcherProvider = alertDispatcherProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {
        String correlationId = validUuid(request.getHeader(HEADER))
                ? request.getHeader(HEADER)
                : UUID.randomUUID().toString();
        MDC.put(MDC_KEY, correlationId);
        response.setHeader(HEADER, correlationId);
        Throwable thrown = null;
        try {
            filterChain.doFilter(request, response);
        } catch (ServletException | IOException | RuntimeException ex) {
            thrown = ex;
            throw ex;
        } finally {
            notifyOnServerError(request, response, correlationId, thrown);
            MDC.remove(MDC_KEY);
        }
    }

    private void notifyOnServerError(
            HttpServletRequest request,
            HttpServletResponse response,
            String correlationId,
            Throwable thrown) {
        OperationalAlertDispatcher dispatcher = alertDispatcherProvider == null
                ? null : alertDispatcherProvider.getIfAvailable();
        if (dispatcher == null) {
            return;
        }
        String uri = request.getRequestURI();
        if (uri != null && ("/actuator/health".equals(uri) || uri.startsWith("/actuator/health/"))) {
            return;
        }
        int status = thrown != null ? 500 : response.getStatus();
        if (status < 500) {
            return;
        }
        String normalizedPath = normalizePath(uri);
        String routeKey = boundedRouteKey(normalizedPath);
        String method = request.getMethod() == null ? "UNKNOWN" : request.getMethod();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("method", method);
        details.put("path", normalizedPath);
        details.put("status", String.valueOf(status));
        details.put("correlationId", correlationId);
        if (thrown != null) {
            details.put("exception", thrown.getClass().getSimpleName());
        }
        dispatcher.notifyOneShotIncident(
                "HTTP_5XX:" + method + ":" + routeKey,
                OperationalAlertDispatcher.Severity.CRITICAL,
                "HTTP " + status + " on " + method + " " + routeKey,
                "Backend returned a server error response.",
                details);
    }

    static String normalizePath(String uri) {
        if (uri == null || uri.isBlank()) {
            return "/";
        }
        String withoutUuid = UUID_SEGMENT.matcher(uri).replaceAll("{id}");
        return NUMERIC_SEGMENT.matcher(withoutUuid).replaceAll("{id}");
    }

    static String boundedRouteKey(String normalizedPath) {
        if (normalizedPath == null || normalizedPath.isBlank() || "/".equals(normalizedPath)) {
            return "/";
        }
        String[] segments = normalizedPath.split("/");
        StringBuilder key = new StringBuilder();
        int count = 0;
        for (String segment : segments) {
            if (segment.isEmpty()) {
                continue;
            }
            key.append('/').append(segment);
            count++;
            if (count == 2) {
                break;
            }
        }
        return key.isEmpty() ? "/" : key.toString();
    }

    private boolean validUuid(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
