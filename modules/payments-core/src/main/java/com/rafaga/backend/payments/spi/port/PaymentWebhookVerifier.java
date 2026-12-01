package com.rafaga.backend.payments.spi.port;

import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.Map;

public interface PaymentWebhookVerifier {

    PaymentProvider provider();

    NormalizedPaymentEvent verifyAndParse(
            PaymentGatewayCredentials credentials,
            Map<String, String> headers,
            String rawBody);
}
