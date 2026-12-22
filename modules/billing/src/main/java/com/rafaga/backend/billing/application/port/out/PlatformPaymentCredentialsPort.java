package com.rafaga.backend.billing.application.port.out;

import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;

/**
 * Resolves Rafaga's central platform credentials for the requested payment provider.
 */
public interface PlatformPaymentCredentialsPort {

    PaymentGatewayCredentials getCredentials(PaymentProvider provider);

    default Integer defaultExpirationSeconds(PaymentProvider provider) {
        return null;
    }
}
