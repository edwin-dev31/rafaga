package com.rafaga.backend.payments.provider.wompi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class WompiWebhookVerifierTest {

    private static final String SECRET = "test_events_2RUOT30293";
    private final WompiWebhookVerifier verifier = new WompiWebhookVerifier(new ObjectMapper());

    @Test
    void verifiesValidSignatureAndNormalizesTransactionUpdatedEvent() throws Exception {
        String txId = "1292-1602113476-10985";
        String status = "APPROVED";
        long amountInCents = 11_990_000L;
        long timestamp = 1732900000L;
        String checksumUpper = sha256Hex(txId + status + amountInCents + timestamp + SECRET).toUpperCase(Locale.ROOT);

        String payload = """
                {
                  "event": "transaction.updated",
                  "data": {
                    "transaction": {
                      "id": "%s",
                      "reference": "RFG-M-202612-9c4d1a2b",
                      "amount_in_cents": %d,
                      "currency": "COP",
                      "status": "%s",
                      "payment_method_type": "PSE",
                      "payment_link_id": "3Z0Cfi"
                    }
                  },
                  "environment": "test",
                  "signature": {
                    "properties": [
                      "transaction.id",
                      "transaction.status",
                      "transaction.amount_in_cents"
                    ],
                    "checksum": "%s"
                  },
                  "timestamp": %d,
                  "sent_at": "2026-11-30T15:00:00.000Z"
                }
                """.formatted(txId, amountInCents, status, checksumUpper, timestamp);

        PaymentGatewayCredentials credentials = credentialsWithSecret(SECRET);

        NormalizedPaymentEvent event = verifier.verifyAndParse(
                credentials,
                Map.of("X-Event-Checksum", checksumUpper),
                payload);

        assertThat(event.provider()).isEqualTo(PaymentProvider.WOMPI);
        assertThat(event.eventType()).isEqualTo("transaction.updated");
        assertThat(event.providerTransactionId()).isEqualTo(txId);
        assertThat(event.providerPaymentLinkId()).isEqualTo("3Z0Cfi");
        assertThat(event.reference()).isEqualTo("RFG-M-202612-9c4d1a2b");
        assertThat(event.status()).isEqualTo(NormalizedTransactionStatus.APPROVED);
        assertThat(event.amountInMinorUnits()).isEqualTo(amountInCents);
        assertThat(event.currency()).isEqualTo("COP");
        assertThat(event.paymentMethodType()).isEqualTo("PSE");
        assertThat(event.providerEventKey()).isEqualTo("transaction.updated:" + txId + ":APPROVED:" + timestamp);
        assertThat(event.rawPayload()).isEqualTo(payload);
    }

    @Test
    void rejectsTamperedPayload() throws Exception {
        String txId = "tx-100";
        long timestamp = 1732900001L;
        String validChecksumForOriginal = sha256Hex(txId + "APPROVED" + 10_000_000L + timestamp + SECRET);

        String tamperedPayload = """
                {
                  "event": "transaction.updated",
                  "data": {
                    "transaction": {
                      "id": "%s",
                      "amount_in_cents": 100,
                      "currency": "COP",
                      "status": "APPROVED"
                    }
                  },
                  "signature": {
                    "properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"],
                    "checksum": "%s"
                  },
                  "timestamp": %d
                }
                """.formatted(txId, validChecksumForOriginal, timestamp);

        assertThatThrownBy(() -> verifier.verifyAndParse(
                credentialsWithSecret(SECRET),
                Map.of("X-Event-Checksum", validChecksumForOriginal),
                tamperedPayload))
                .isInstanceOf(InvalidWebhookSignatureException.class);
    }

    @Test
    void rejectsWrongEventsSecret() throws Exception {
        String txId = "tx-200";
        long timestamp = 1732900002L;
        String checksum = sha256Hex(txId + "DECLINED" + 500_000L + timestamp + "other_secret");

        String payload = """
                {
                  "event": "transaction.updated",
                  "data": {
                    "transaction": {
                      "id": "%s",
                      "amount_in_cents": 500000,
                      "currency": "COP",
                      "status": "DECLINED"
                    }
                  },
                  "signature": {
                    "properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"],
                    "checksum": "%s"
                  },
                  "timestamp": %d
                }
                """.formatted(txId, checksum, timestamp);

        assertThatThrownBy(() -> verifier.verifyAndParse(
                credentialsWithSecret(SECRET),
                Map.of("x-event-checksum", checksum),
                payload))
                .isInstanceOf(InvalidWebhookSignatureException.class);
    }

    @Test
    void rejectsMissingChecksumInHeaderAndBody() {
        String payload = """
                {
                  "event": "transaction.updated",
                  "data": {
                    "transaction": {
                      "id": "tx-300",
                      "amount_in_cents": 500000,
                      "currency": "COP",
                      "status": "APPROVED"
                    }
                  },
                  "signature": {
                    "properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"]
                  },
                  "timestamp": 1732900003
                }
                """;

        assertThatThrownBy(() -> verifier.verifyAndParse(
                credentialsWithSecret(SECRET),
                Map.of(),
                payload))
                .isInstanceOf(InvalidWebhookSignatureException.class);
    }

    @Test
    void verifiesEventsIndependentlyWithDifferentSecrets() throws Exception {
        long timestamp = 1732900010L;
        String checksumA = sha256Hex("tx-A" + "APPROVED" + 1000L + timestamp + "secret_A");
        String checksumB = sha256Hex("tx-B" + "PENDING" + 2000L + timestamp + "secret_B");

        String payloadA = """
                {
                  "event": "transaction.updated",
                  "data": {"transaction": {"id": "tx-A", "amount_in_cents": 1000, "currency": "COP", "status": "APPROVED"}},
                  "signature": {"properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"], "checksum": "%s"},
                  "timestamp": %d
                }
                """.formatted(checksumA, timestamp);
        String payloadB = """
                {
                  "event": "transaction.updated",
                  "data": {"transaction": {"id": "tx-B", "amount_in_cents": 2000, "currency": "COP", "status": "PENDING"}},
                  "signature": {"properties": ["transaction.id", "transaction.status", "transaction.amount_in_cents"], "checksum": "%s"},
                  "timestamp": %d
                }
                """.formatted(checksumB, timestamp);

        NormalizedPaymentEvent eventA = verifier.verifyAndParse(credentialsWithSecret("secret_A"), Map.of(), payloadA);
        NormalizedPaymentEvent eventB = verifier.verifyAndParse(credentialsWithSecret("secret_B"), Map.of(), payloadB);

        assertThat(eventA.providerTransactionId()).isEqualTo("tx-A");
        assertThat(eventA.status()).isEqualTo(NormalizedTransactionStatus.APPROVED);
        assertThat(eventB.providerTransactionId()).isEqualTo("tx-B");
        assertThat(eventB.status()).isEqualTo(NormalizedTransactionStatus.PENDING);
    }

    private static PaymentGatewayCredentials credentialsWithSecret(String secret) {
        return new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "https://sandbox.wompi.co",
                "https://checkout.wompi.co/l",
                "prv_test_dummy",
                secret);
    }

    private static String sha256Hex(String input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
        return HexFormat.of().formatHex(hash);
    }
}
