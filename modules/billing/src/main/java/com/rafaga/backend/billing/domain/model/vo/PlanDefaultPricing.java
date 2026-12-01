package com.rafaga.backend.billing.domain.model.vo;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;

public record PlanDefaultPricing(
        long developmentTotalCop,
        long monthlyAmountCop) {

    public PlanDefaultPricing {
        if (developmentTotalCop <= 0 || monthlyAmountCop <= 0) {
            throw new BillingException(
                    BillingErrorCode.BILLING_SETTINGS_INVALID,
                    "Plan default amounts must be positive integers in COP");
        }
    }
}
