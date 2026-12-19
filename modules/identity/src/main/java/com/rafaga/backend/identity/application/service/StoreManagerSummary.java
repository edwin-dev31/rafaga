package com.rafaga.backend.identity.application.service;

import com.rafaga.backend.identity.domain.model.UserStatus;

public record StoreManagerSummary(
        String id,
        String username,
        String email,
        UserStatus status,
        String tenantId,
        String tenantName) {
}
