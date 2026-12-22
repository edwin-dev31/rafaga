package com.rafaga.backend.payments.spi.model;

import java.time.Instant;
import java.util.Objects;

public record PaymentCollectionStatus(
        PaymentProvider provider,
        String reference,
        NormalizedTransactionStatus status,
        long amountInMinorUnits,
        String currency,
        String paymentKey,
        String qrCodeDataUri,
        Instant expiresAt,
        Instant collectedAt,
        String payerName,
        String payerDocumentType,
        String payerDocumentNumber) {

    public PaymentCollectionStatus {
        Objects.requireNonNull(provider, "provider must not be null");
        if (reference == null || reference.isBlank()) {
            throw new IllegalArgumentException("reference must not be blank");
        }
        Objects.requireNonNull(status, "status must not be null");
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
    }
}
