package com.rafaga.backend.billing.application.port.out;

public record TenantSummary(
        String tenantId,
        String name,
        String planId,
        boolean active) {
}
