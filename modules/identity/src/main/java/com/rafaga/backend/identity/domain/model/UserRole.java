package com.rafaga.backend.identity.domain.model;

import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

public enum UserRole {
    CUSTOMER("CUSTOMER", false),
    STORE_MANAGER("STORE_MANAGER", false),
    SUPER_ADMIN("SUPER_ADMIN", true);

    private static final Map<String, UserRole> BY_NAME = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(UserRole::roleName, Function.identity()));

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

    public static Optional<UserRole> findByRoleName(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(BY_NAME.get(name));
    }

    public static boolean isManagedRoleName(String name) {
        return name != null && BY_NAME.containsKey(name);
    }
}
