package com.rafaga.backend.payments.spi.model;

public record CreatePaymentLinkRequest(
        String name,
        String description,
        long amountInMinorUnits,
        String currency,
        String reference,
        boolean singleUse,
        boolean collectShipping,
        Integer expirationSeconds) {

    public CreatePaymentLinkRequest(
            String name,
            String description,
            long amountInMinorUnits,
            String currency,
            String reference,
            boolean singleUse,
            boolean collectShipping) {
        this(name, description, amountInMinorUnits, currency, reference, singleUse, collectShipping, null);
    }

    public CreatePaymentLinkRequest {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("name must not be blank");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("description must not be blank");
        }
        if (amountInMinorUnits <= 0) {
            throw new IllegalArgumentException("amountInMinorUnits must be positive");
        }
        if (currency == null || currency.isBlank()) {
            throw new IllegalArgumentException("currency must not be blank");
        }
        if (expirationSeconds != null && expirationSeconds <= 0) {
            throw new IllegalArgumentException("expirationSeconds must be positive when provided");
        }
    }
}
