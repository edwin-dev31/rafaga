package com.rafaga.backend.billing.infrastructure.web.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

public record UpsertBillingProfileRequest(
        @NotBlank @Email String billingEmail,
        @Positive long developmentTotalCop,
        @Positive long developmentFirstCop,
        @Positive long developmentSecondCop,
        @Positive long monthlyAmountCop,
        String notes) {
}
