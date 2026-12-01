package com.rafaga.backend.billing.application.command;

import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;

public record ChargeFilterCommand(
        String tenantId,
        ChargeType type,
        ChargeStatus status) {
}
