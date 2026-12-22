package com.rafaga.backend.payments.spi.model;

import java.time.Instant;
import java.util.Objects;

public record PaymentLinkResult(
        PaymentProvider provider,
        String providerPaymentLinkId,
        String paymentUrl,
        String paymentKey,
        String qrCodeDataUri,
        Instant expiresAt) {

    public PaymentLinkResult(
            PaymentProvider provider,
            String providerPaymentLinkId,
            String paymentUrl) {
        this(provider, providerPaymentLinkId, paymentUrl, null, null, null);
    }

    public PaymentLinkResult {
        Objects.requireNonNull(provider, "provider must not be null");
        if (providerPaymentLinkId == null || providerPaymentLinkId.isBlank()) {
            throw new IllegalArgumentException("providerPaymentLinkId must not be blank");
        }
        if (paymentUrl == null || paymentUrl.isBlank()) {
            throw new IllegalArgumentException("paymentUrl must not be blank");
        }
    }
}
