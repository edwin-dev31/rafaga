package com.rafaga.backend.billing.application.command;

import java.time.LocalDate;

public record RequestDevelopmentChargeCommand(
        Long amountCop,
        LocalDate dueDate) {
}
