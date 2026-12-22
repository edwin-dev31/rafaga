package com.rafaga.backend.billing.application.dto;

import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingProfileSummaryDto {
    private final UUID profileId;
    private final String tenantId;
    private final String tenantName;
    private final String planId;
    private final String billingEmail;
    private final String customerDocumentNumber;
    private final long developmentTotalCop;
    private final String developmentFirstStatus;
    private final String developmentSecondStatus;
    private final long monthlyAmountCop;
    private final String subscriptionStatus;
    private final LocalDate nextDueDate;
    private final int overdueChargesCount;
}
