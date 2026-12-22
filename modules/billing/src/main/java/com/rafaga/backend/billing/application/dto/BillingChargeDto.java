package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.BillingCharge;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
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
    private final String providerPaymentKey;
    private final Instant providerQrExpiresAt;
    private final String providerTransactionId;
    private final String paymentMethodType;
    private final Instant paidAt;
    private final Instant overdueAt;
    private final Instant cancelledAt;
    private final String cancelReason;
    private final Boolean emailSent;
    private final Instant createdAt;

    public static BillingChargeDto from(BillingCharge charge, Boolean emailSent) {
        return populateBase(BillingChargeDto.builder(), charge)
                .emailSent(emailSent)
                .createdAt(charge.getCreatedAt())
                .build();
    }

    protected static <B extends BillingChargeDtoBuilder<?, ?>> B populateBase(B builder, BillingCharge charge) {
        builder.id(charge.getId())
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
                .providerPaymentKey(charge.getProviderPaymentKey())
                .providerQrExpiresAt(charge.getProviderQrExpiresAt())
                .providerTransactionId(charge.getProviderTransactionId())
                .paymentMethodType(charge.getPaymentMethodType())
                .paidAt(charge.getPaidAt())
                .overdueAt(charge.getOverdueAt())
                .cancelledAt(charge.getCancelledAt())
                .cancelReason(charge.getCancelReason());
        return builder;
    }
}
