package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.BillingCharge;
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
public class BillingChargeDto {
    private final UUID id;
    private final String tenantId;
    private final String chargeType;
    private final String status;
    private final String billingPeriod;
    private final String concept;
    private final long amountCop;
    private final String currency;
    private final LocalDate issueDate;
    private final LocalDate dueDate;
    private final String reference;
    private final String paymentProvider;
    private final String providerPaymentLinkId;
    private final String providerPaymentUrl;
    private final String providerTransactionId;
    private final String paymentMethodType;
    private final Instant paidAt;
    private final Instant overdueAt;
    private final Instant cancelledAt;
    private final String cancelReason;
    private final Boolean emailSent;
    private final Instant createdAt;

    public static BillingChargeDto from(BillingCharge charge, Boolean emailSent) {
        return BillingChargeDto.builder()
                .id(charge.getId())
                .tenantId(charge.getTenantId())
                .chargeType(charge.getChargeType().name())
                .status(charge.getStatus().name())
                .billingPeriod(charge.getBillingPeriod())
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .currency(charge.getCurrency())
                .issueDate(charge.getIssueDate())
                .dueDate(charge.getDueDate())
                .reference(charge.getReference())
                .paymentProvider(charge.getPaymentProvider().name())
                .providerPaymentLinkId(charge.getProviderPaymentLinkId())
                .providerPaymentUrl(charge.getProviderPaymentUrl())
                .providerTransactionId(charge.getProviderTransactionId())
                .paymentMethodType(charge.getPaymentMethodType())
                .paidAt(charge.getPaidAt())
                .overdueAt(charge.getOverdueAt())
                .cancelledAt(charge.getCancelledAt())
                .cancelReason(charge.getCancelReason())
                .emailSent(emailSent)
                .createdAt(charge.getCreatedAt())
                .build();
    }
}
