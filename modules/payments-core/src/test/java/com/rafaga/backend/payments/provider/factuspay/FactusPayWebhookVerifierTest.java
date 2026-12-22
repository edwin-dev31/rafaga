package com.rafaga.backend.payments.provider.factuspay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class FactusPayWebhookVerifierTest {

    private static final String WEBHOOK_KEY = "factus_pay_webhook_secret_key_1234567890";

    private final FactusPayWebhookVerifier verifier = new FactusPayWebhookVerifier(new ObjectMapper());

    private final PaymentGatewayCredentials credentials = new PaymentGatewayCredentials(
            PaymentProvider.FACTUS_PAY,
            "https://pay-api-sandbox.factus.com.co",
            "https://pay.rafaga.app",
            "1|token",
            WEBHOOK_KEY);

    @Test
    void verifiesValidKeyAndNormalizesPaidWebhook() {
        String rawBody = """
                {
                  "data": {
                    "reference_code": "RFG-M-202612-12345678",
                    "amount": 150000.0,
                    "status": "paid",
                    "created_at": "2026-12-01T15:20:00.000000Z",
                    "qr_expires_at": null,
                    "payer": {
                      "name": "Juan Perez",
                      "document_type": "CC",
                      "document_number": "1234567890"
                    },
                    "qr": null
                  }
                }
                """;

        NormalizedPaymentEvent event = verifier.verifyAndParse(
                credentials,
                Map.of("Content-Type", "application/json"),
                Map.of("key", WEBHOOK_KEY),
                rawBody);

        assertThat(event.provider()).isEqualTo(PaymentProvider.FACTUS_PAY);
        assertThat(event.providerEventKey()).isEqualTo("collection.paid:RFG-M-202612-12345678");
        assertThat(event.eventType()).isEqualTo("collection.paid");
        assertThat(event.providerTransactionId()).isEqualTo("factuspay:RFG-M-202612-12345678");
        assertThat(event.providerPaymentLinkId()).isEqualTo("RFG-M-202612-12345678");
        assertThat(event.reference()).isEqualTo("RFG-M-202612-12345678");
        assertThat(event.status()).isEqualTo(NormalizedTransactionStatus.APPROVED);
        assertThat(event.amountInMinorUnits()).isEqualTo(15_000_000L);
        assertThat(event.currency()).isEqualTo("COP");
        assertThat(event.paymentMethodType()).isEqualTo("BRE_B");
    }

    @Test
    void acceptsPaidWebhookWithoutPayerObject() {
        String rawBody = """
                {
                  "data": {
                    "reference_code": "RFG-D1-20261221-aabbccdd",
                    "amount": 124750,
                    "status": "paid",
                    "created_at": "28-10-2026 08:03:04 PM"
                  }
                }
                """;

        NormalizedPaymentEvent event = verifier.verifyAndParse(
                credentials, Map.of(), Map.of("key", WEBHOOK_KEY), rawBody);

        assertThat(event.status()).isEqualTo(NormalizedTransactionStatus.APPROVED);
        assertThat(event.amountInMinorUnits()).isEqualTo(12_475_000L);
    }

    @Test
    void rejectsMissingOrInvalidWebhookKey() {
        String rawBody = """
                {"data":{"reference_code":"RFG-1","amount":50000,"status":"paid"}}
                """;

        assertThatThrownBy(() -> verifier.verifyAndParse(credentials, Map.of(), Map.of(), rawBody))
                .isInstanceOf(InvalidWebhookSignatureException.class)
                .hasMessageContaining("Missing");

        assertThatThrownBy(() -> verifier.verifyAndParse(credentials, Map.of(), Map.of("key", "wrong-key"), rawBody))
                .isInstanceOf(InvalidWebhookSignatureException.class)
                .hasMessageContaining("verification failed");
    }

    @Test
    void rejectsMalformedPayloadOrWrongProvider() {
        assertThatThrownBy(() -> verifier.verifyAndParse(credentials, Map.of(), Map.of("key", WEBHOOK_KEY), "not-json"))
                .isInstanceOf(InvalidWebhookSignatureException.class);

        PaymentGatewayCredentials wompiCreds = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI, "https://sandbox.wompi.co", "https://checkout.wompi.co/l", "k", WEBHOOK_KEY);
        assertThatThrownBy(() -> verifier.verifyAndParse(wompiCreds, Map.of(), Map.of("key", WEBHOOK_KEY), "{}"))
                .isInstanceOf(PaymentGatewayException.class);
    }
}
