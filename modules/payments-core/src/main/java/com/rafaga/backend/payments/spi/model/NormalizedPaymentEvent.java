package com.rafaga.backend.payments.spi.model;

import java.util.Objects;

public record NormalizedPaymentEvent(
        PaymentProvider provider,
        String providerEventKey,
        String eventType,
        String providerTransactionId,
        String providerPaymentLinkId,
        String reference,
        NormalizedTransactionStatus status,
        long amountInMinorUnits,
        String currency,
        String paymentMethodType,
        String rawPayload) {

    public NormalizedPaymentEvent {
        Objects.requireNonNull(provider, "provider must not be null");
        if (providerEventKey == null || providerEventKey.isBlank()) {
            throw new IllegalArgumentException("providerEventKey must not be blank");
        }
        if (eventType == null || eventType.isBlank()) {
            throw new IllegalArgumentException("eventType must not be blank");
        }
    }
}
