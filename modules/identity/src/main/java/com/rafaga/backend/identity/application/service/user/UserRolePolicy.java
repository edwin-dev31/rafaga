package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.common.application.tenant.TenantContextNotSetException;
import com.rafaga.backend.identity.application.exception.UnauthenticatedUserException;
import com.rafaga.backend.identity.domain.model.UserRole;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

public final class UserRolePolicy {
    private UserRolePolicy() {
    }

    public static boolean isStoreAdminRole(List<String> roles) {
        return roles != null
                && roles.contains(UserRole.STORE_MANAGER.roleName())
                && !roles.contains(UserRole.SUPER_ADMIN.roleName());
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
            if (value instanceof String role && UserRole.isManagedRoleName(role)) {
                target.add(role);
            }
        }
    }
}
