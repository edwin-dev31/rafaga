package com.rafaga.backend.billing.infrastructure.web.request;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record ActivateSubscriptionRequest(
        Long monthlyAmountCop,
        @NotNull LocalDate firstBillingDate,
        Integer billingDayOfMonth) {
}
