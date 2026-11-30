package com.rafaga.backend.billing.domain.model.enums;

public enum ChargeStatus {
    PENDING,
    PAID,
    OVERDUE,
    CANCELLED;

    public boolean canTransitionTo(ChargeStatus target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case PENDING -> target == PAID || target == OVERDUE || target == CANCELLED;
            case OVERDUE -> target == PAID || target == CANCELLED;
            case PAID, CANCELLED -> false;
        };
    }
}
