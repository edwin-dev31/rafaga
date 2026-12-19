package com.rafaga.backend.identity.application.service;

import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import java.util.List;
import java.util.UUID;

public record UserProfile(
        UUID id,
        String username,
        String firstName,
        String lastName,
        String email,
        UserStatus status,
        List<UserRole> roles) {
    public UserProfile(UUID id, String username, String email, UserStatus status) {
        this(id, username, null, null, email, status, List.of());
    }

    public UserProfile(UUID id, String username, String email, UserStatus status, List<UserRole> roles) {
        this(id, username, null, null, email, status, roles);
    }

    public UserProfile {
        roles = roles == null ? List.of() : List.copyOf(roles);
    }

    public static UserProfile from(User user) {
        return from(user, List.of());
    }

    public static UserProfile from(User user, List<UserRole> roles) {
        return new UserProfile(user.getId(), user.getUsername(), null, null, user.getEmail(), user.getStatus(), roles);
    }

    public static UserProfile from(User user, String firstName, String lastName, List<UserRole> roles) {
        return new UserProfile(user.getId(), user.getUsername(), firstName, lastName, user.getEmail(), user.getStatus(), roles);
    }
}
