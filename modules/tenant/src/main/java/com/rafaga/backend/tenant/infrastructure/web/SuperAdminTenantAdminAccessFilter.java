package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.tenant.application.service.TenantSuperAdminAccessService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Prevents non-owner, non-delegated SUPER_ADMIN accounts from administering another SUPER_ADMIN's
 * tenant (including indirect privilege escalation via /api/admin/tenants/{tenantId}/users).
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 1)
public class SuperAdminTenantAdminAccessFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(SuperAdminTenantAdminAccessFilter.class);
    private static final String PREFIX = "/api/admin/tenants/";

    private final ObjectProvider<TenantSuperAdminAccessService> accessServiceProvider;

    public SuperAdminTenantAdminAccessFilter(ObjectProvider<TenantSuperAdminAccessService> accessServiceProvider) {
        this.accessServiceProvider = accessServiceProvider;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String uri = request.getRequestURI();
        return uri == null || !uri.startsWith(PREFIX) || uri.length() <= PREFIX.length();
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain)
            throws ServletException, IOException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof Jwt jwt
                && isSuperAdmin(authentication)) {
            String tenantId = extractTenantId(request.getRequestURI());
            TenantSuperAdminAccessService accessService = accessServiceProvider.getIfAvailable();
            if (tenantId != null && accessService != null
                    && !accessService.hasAdminManagementAccess(tenantId, jwt.getSubject())) {
                log.warn("SUPER_ADMIN admin access denied tenantId={} actor={} path={}",
                        tenantId, jwt.getSubject(), request.getRequestURI());
                response.sendError(HttpServletResponse.SC_FORBIDDEN,
                        "SUPER_ADMIN is not authorized to manage this tenant");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private static String extractTenantId(String uri) {
        String remainder = uri.substring(PREFIX.length());
        int slash = remainder.indexOf('/');
        String candidate = slash >= 0 ? remainder.substring(0, slash) : remainder;
        return candidate.isBlank() ? null : candidate;
    }

    private static boolean isSuperAdmin(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_SUPER_ADMIN".equals(authority.getAuthority()));
    }
}
