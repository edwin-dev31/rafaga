package com.rafaga.backend.billing.domain.model.vo;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class CommercialTerms {
    private final String tenantNameSnapshot;
    private final String planIdSnapshot;
    private final String billingEmail;
    private final String customerDocumentNumber;
    private final long developmentTotalCop;
    private final long developmentFirstCop;
    private final long developmentSecondCop;
    private final long monthlyAmountCop;
    private final String notes;
}
