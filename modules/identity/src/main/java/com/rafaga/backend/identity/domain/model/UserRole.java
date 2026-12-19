package com.rafaga.backend.identity.domain.model;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

public enum UserRole {
    CUSTOMER("CUSTOMER", false),
    STORE_MANAGER("STORE_MANAGER", false),
    SUPER_ADMIN("SUPER_ADMIN", true);

    private static final Set<String> MANAGED_ROLE_NAMES = Arrays.stream(values())
            .map(UserRole::roleName)
            .collect(Collectors.toUnmodifiableSet());

    private final String roleName;
    private final boolean platformScoped;

    UserRole(String roleName, boolean platformScoped) {
        this.roleName = roleName;
        this.platformScoped = platformScoped;
    }

    public String roleName() {
        return roleName;
    }

    public boolean isPlatformScoped() {
        return platformScoped;
    }

    public static UserRole defaultRole() {
        return CUSTOMER;
    }

    public static UserRole orDefault(UserRole role) {
        return role != null ? role : defaultRole();
    }

    public static boolean isManagedRoleName(String name) {
        return name != null && MANAGED_ROLE_NAMES.contains(name);
    }
}
