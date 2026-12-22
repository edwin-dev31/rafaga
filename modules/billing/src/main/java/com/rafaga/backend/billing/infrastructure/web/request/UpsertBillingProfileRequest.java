package com.rafaga.backend.billing.infrastructure.web.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record UpsertBillingProfileRequest(
        @NotBlank @Email String billingEmail,
        @Positive long developmentTotalCop,
        @Positive long developmentFirstCop,
        @Positive long developmentSecondCop,
        @Positive long monthlyAmountCop,
        String notes,
        @Size(max = 32) String customerDocumentNumber) {

    public UpsertBillingProfileRequest(
            String billingEmail,
            long developmentTotalCop,
            long developmentFirstCop,
            long developmentSecondCop,
            long monthlyAmountCop,
            String notes) {
        this(billingEmail, developmentTotalCop, developmentFirstCop, developmentSecondCop, monthlyAmountCop, notes, null);
    }
}
