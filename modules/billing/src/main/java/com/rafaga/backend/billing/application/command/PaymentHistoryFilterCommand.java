package com.rafaga.backend.billing.application.command;

import java.time.LocalDate;

public record PaymentHistoryFilterCommand(
        String tenantId,
        LocalDate from,
        LocalDate to) {
}
