package com.rafaga.backend.billing.application.command;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UpsertBillingProfileCommand {
    private final String billingEmail;
    private final String customerDocumentNumber;
    private final long developmentTotalCop;
    private final long developmentFirstCop;
    private final long developmentSecondCop;
    private final long monthlyAmountCop;
    private final String notes;
}
