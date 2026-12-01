package com.rafaga.backend.billing.application.command;

import java.time.LocalDate;

public record ActivateSubscriptionCommand(
        Long monthlyAmountCop,
        LocalDate firstBillingDate,
        Integer billingDayOfMonth) {
}
