package com.rafaga.backend.payments.spi.model;

import java.util.Locale;
import java.util.Optional;

public enum PaymentProvider {
    WOMPI,
    FACTUS_PAY;

    public static Optional<PaymentProvider> fromCode(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        String normalized = code.trim().toUpperCase(Locale.ROOT);
        for (PaymentProvider provider : values()) {
            if (provider.name().equals(normalized)) {
                return Optional.of(provider);
            }
        }
        return Optional.empty();
    }
}
