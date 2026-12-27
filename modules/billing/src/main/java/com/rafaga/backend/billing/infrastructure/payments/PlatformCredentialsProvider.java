package com.rafaga.backend.billing.infrastructure.payments;

import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import com.rafaga.backend.payments.spi.exception.UnsupportedPaymentProviderException;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * Provides Rafaga's central platform payment gateway credentials to {@code modules:billing}.
 */
@Component
public class PlatformCredentialsProvider implements PlatformPaymentCredentialsPort {

    private final BillingProperties billingProperties;

    public PlatformCredentialsProvider(BillingProperties billingProperties) {
        this.billingProperties = Objects.requireNonNull(billingProperties, "billingProperties must not be null");
    }

    @Override
    public PaymentGatewayCredentials getCredentials(PaymentProvider provider) {
        if (provider == null) {
            throw new UnsupportedPaymentProviderException("Payment provider must not be null");
        }
        return switch (provider) {
            case WOMPI -> {
                BillingProperties.Wompi wompi = billingProperties.getProviders().getWompi();
                yield new PaymentGatewayCredentials(
                        PaymentProvider.WOMPI,
                        wompi.getBaseUrl(),
                        wompi.getCheckoutBaseUrl(),
                        wompi.getPrivateKey(),
                        wompi.getEventsSecret());
            }
            case MANUAL -> new PaymentGatewayCredentials(
                    PaymentProvider.MANUAL, null, null, null, null);
        };
    }
}
