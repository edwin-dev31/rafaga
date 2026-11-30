package com.rafaga.backend.billing.domain.model.vo;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SubscriptionActivation {
    private final Long monthlyAmountCop;
    private final LocalDate firstBillingDate;
    private final Integer billingDayOfMonth;
}
