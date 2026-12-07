package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.identity.application.service.UserProfile;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.common.application.tenant.TenantContextNotSetException;
import com.rafaga.backend.identity.application.exception.UnauthenticatedUserException;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

public final class UserRolePolicy {
    private static final Set<String> ALLOWED_ROLES = Set.of("SUPER_ADMIN", "STORE_MANAGER", "CUSTOMER");

    private UserRolePolicy() {
    }

    public static String normalizeRole(String requestedRole) {
        if (requestedRole == null || requestedRole.isBlank()) {
            return "STORE_MANAGER";
        }
        return normalizeExplicitRole(requestedRole);
    }

    public static String normalizeExplicitRole(String requestedRole) {
        if (requestedRole == null || requestedRole.isBlank()) {
            throw new IllegalArgumentException("Role must not be blank");
        }
        String normalized = requestedRole.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_ROLES.contains(normalized)) {
            throw new IllegalArgumentException("Unsupported role: " + requestedRole);
        }
        return normalized;
    }

    public static List<String> normalizeRoleList(List<String> requestedRoles) {
        if (requestedRoles == null || requestedRoles.isEmpty()) {
            throw new IllegalArgumentException("At least one role must be provided");
        }
        Set<String> normalized = new LinkedHashSet<>();
        for (String role : requestedRoles) {
            normalized.add(normalizeExplicitRole(role));
        }
        return List.copyOf(normalized);
    }

    public static boolean isStoreAdminRole(List<String> roles) {
        return roles != null && roles.contains("STORE_MANAGER") && !roles.contains("SUPER_ADMIN");
    }

    public static List<String> safeRoles(List<String> roles) {
        return roles == null ? List.of() : List.copyOf(roles);
    }

    public static List<String> rolesFromJwt(Jwt jwt) {
        Set<String> roles = new LinkedHashSet<>();
        collectManagedRoles(jwt.getClaim("roles"), roles);
        Object realmAccess = jwt.getClaim("realm_access");
        if (realmAccess instanceof Map<?, ?> claims) {
            collectManagedRoles(claims.get("roles"), roles);
        }
        return roles.stream().sorted().toList();
    }

    public static UUID parseSubjectUuid(String subject) {
        try {
            return UUID.fromString(subject);
        } catch (RuntimeException ex) {
            return UUID.nameUUIDFromBytes(subject.getBytes(StandardCharsets.UTF_8));
        }
    }

    public static Jwt currentJwt() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof Jwt jwt)) {
            throw new UnauthenticatedUserException();
        }
        return jwt;
    }

    public static String optionalCurrentTenantId() {
        try {
            return TenantContext.getCurrentTenantId();
        } catch (TenantContextNotSetException ex) {
            return null;
        }
    }

    private static void collectManagedRoles(Object claim, Set<String> target) {
        if (!(claim instanceof Collection<?> values)) {
            return;
        }
        for (Object value : values) {
            if (value instanceof String role && ALLOWED_ROLES.contains(role)) {
                target.add(role);
            }
        }
    }
}
