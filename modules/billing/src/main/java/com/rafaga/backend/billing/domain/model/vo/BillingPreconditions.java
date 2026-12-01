package com.rafaga.backend.billing.domain.model.vo;

public final class BillingPreconditions {

    private BillingPreconditions() {
    }

    public static String requireNonBlank(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " must not be blank");
        }
        return value.trim();
    }
}
