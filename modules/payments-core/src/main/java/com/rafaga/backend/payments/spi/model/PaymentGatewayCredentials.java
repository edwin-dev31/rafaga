package com.rafaga.backend.payments.spi.model;

import java.util.Objects;

public record PaymentGatewayCredentials(
        PaymentProvider provider,
        String baseUrl,
        String checkoutBaseUrl,
        String privateKey,
        String eventsSecret) {

    public PaymentGatewayCredentials {
        Objects.requireNonNull(provider, "provider must not be null");
    }

    @Override
    public String toString() {
        return "PaymentGatewayCredentials[provider=" + provider
                + ", baseUrl=" + baseUrl
                + ", checkoutBaseUrl=" + checkoutBaseUrl
                + ", privateKey=[REDACTED]"
                + ", eventsSecret=[REDACTED]]";
    }
}
