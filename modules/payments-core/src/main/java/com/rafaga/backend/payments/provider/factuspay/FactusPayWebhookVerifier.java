package com.rafaga.backend.payments.provider.factuspay;

import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentWebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies FactusPay webhook notifications according to FactusPay's official documentation:
 * compares the {@code key} query parameter in constant time against the configured webhook secret,
 * parses {@code data.reference_code}, {@code data.amount} (COP), and {@code data.status}.
 */
@Component
public class FactusPayWebhookVerifier implements PaymentWebhookVerifier {

    private static final String KEY_PARAM = "key";
    private static final String CURRENCY_COP = "COP";
    private static final String PAYMENT_METHOD_BRE_B = "BRE_B";

    private final ObjectMapper objectMapper;

    public FactusPayWebhookVerifier(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.FACTUS_PAY;
    }

    @Override
    public NormalizedPaymentEvent verifyAndParse(
            PaymentGatewayCredentials credentials,
            Map<String, String> headers,
            String rawBody) {
        return verifyAndParse(credentials, headers, Map.of(), rawBody);
    }

    @Override
    public NormalizedPaymentEvent verifyAndParse(
            PaymentGatewayCredentials credentials,
            Map<String, String> headers,
            Map<String, String> queryParams,
            String rawBody) {
        validateCredentials(credentials);
        verifyKey(queryParams, credentials.eventsSecret());
        JsonNode root = parsePayload(rawBody);
        return normalizeEvent(root, rawBody);
    }

    private void verifyKey(Map<String, String> queryParams, String expectedSecret) {
        String providedKey = findParamIgnoreCase(queryParams, KEY_PARAM);
        if (providedKey == null || providedKey.isBlank()) {
            throw new InvalidWebhookSignatureException("Missing FactusPay webhook key query parameter");
        }
        byte[] expectedBytes = expectedSecret.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = providedKey.getBytes(StandardCharsets.UTF_8);
        if (!MessageDigest.isEqual(expectedBytes, providedBytes)) {
            throw new InvalidWebhookSignatureException("FactusPay webhook key verification failed");
        }
    }

    private JsonNode parsePayload(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new InvalidWebhookSignatureException("FactusPay webhook body must not be empty");
        }
        try {
            return objectMapper.readTree(rawBody);
        } catch (RuntimeException ex) {
            throw new InvalidWebhookSignatureException("Invalid JSON payload in FactusPay webhook", ex);
        }
    }

    private NormalizedPaymentEvent normalizeEvent(JsonNode root, String rawBody) {
        JsonNode dataNode = root.path("data");
        if (dataNode.isMissingNode() || !dataNode.isObject()) {
            throw new PaymentGatewayException("Missing data object in FactusPay webhook payload");
        }

        String referenceCode = readRequiredString(dataNode, "reference_code");
        String rawStatus = readRequiredString(dataNode, "status");
        NormalizedTransactionStatus status = FactusPayPaymentGatewayClient.parseStatus(rawStatus);
        long amountInMinorUnits = FactusPayPaymentGatewayClient.parseCopAmountToMinorUnits(dataNode.path("amount"));

        String normalizedRawStatus = rawStatus.trim().toLowerCase(Locale.ROOT);
        String eventType = "collection." + normalizedRawStatus;
        String eventKey = eventType + ":" + referenceCode;
        String transactionId = "factuspay:" + referenceCode;

        return new NormalizedPaymentEvent(
                PaymentProvider.FACTUS_PAY,
                eventKey,
                eventType,
                transactionId,
                referenceCode,
                referenceCode,
                status,
                amountInMinorUnits,
                CURRENCY_COP,
                PAYMENT_METHOD_BRE_B,
                rawBody);
    }

    private void validateCredentials(PaymentGatewayCredentials credentials) {
        Objects.requireNonNull(credentials, "credentials must not be null");
        if (credentials.provider() != PaymentProvider.FACTUS_PAY) {
            throw new PaymentGatewayException(
                    "Invalid credentials provider for FactusPayWebhookVerifier: " + credentials.provider());
        }
        if (credentials.eventsSecret() == null || credentials.eventsSecret().isBlank()) {
            throw new InvalidWebhookSignatureException("FactusPay webhook key must be configured");
        }
    }

    private static String findParamIgnoreCase(Map<String, String> params, String targetLower) {
        if (params == null || params.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(targetLower)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String readRequiredString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || value.asString().isBlank()) {
            throw new PaymentGatewayException("Missing required field in FactusPay webhook: " + field);
        }
        return value.asString();
    }
}
