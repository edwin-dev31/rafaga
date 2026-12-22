package com.rafaga.backend.billing.application.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingProfileDetailDto {
    private final UUID profileId;
    private final String tenantId;
    private final String tenantName;
    private final String planId;
    private final String billingEmail;
    private final String customerDocumentNumber;
    private final long developmentTotalCop;
    private final long developmentFirstCop;
    private final long developmentSecondCop;
    private final String developmentFirstStatus;
    private final UUID developmentFirstChargeId;
    private final String developmentSecondStatus;
    private final UUID developmentSecondChargeId;
    private final long monthlyAmountCop;
    private final String subscriptionStatus;
    private final LocalDate subscriptionStartDate;
    private final Integer billingDayOfMonth;
    private final LocalDate nextDueDate;
    private final boolean hasActiveMonthlyCharge;
    private final String notes;
    private final Instant updatedAt;
}
