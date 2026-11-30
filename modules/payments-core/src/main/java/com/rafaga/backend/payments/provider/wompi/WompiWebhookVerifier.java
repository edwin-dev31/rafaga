package com.rafaga.backend.payments.provider.wompi;

import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentWebhookVerifier;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Verifies Wompi webhook events according to Wompi's official SHA-256 signature algorithm:
 * concatenate values of {@code signature.properties} from {@code data} in order,
 * append {@code timestamp}, append {@code eventsSecret}, hash with SHA-256 hex, and compare
 * in constant time against {@code X-Event-Checksum} and/or {@code signature.checksum}.
 */
@Component
public class WompiWebhookVerifier implements PaymentWebhookVerifier {

    private static final String CHECKSUM_HEADER = "x-event-checksum";

    private final ObjectMapper objectMapper;

    public WompiWebhookVerifier(ObjectMapper objectMapper) {
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.WOMPI;
    }

    @Override
    public NormalizedPaymentEvent verifyAndParse(
            PaymentGatewayCredentials credentials,
            Map<String, String> headers,
            String rawBody) {
        validateCredentials(credentials);
        if (rawBody == null || rawBody.isBlank()) {
            throw new InvalidWebhookSignatureException("Wompi webhook body must not be empty");
        }

        JsonNode root;
        try {
            root = objectMapper.readTree(rawBody);
        } catch (RuntimeException ex) {
            throw new InvalidWebhookSignatureException("Invalid JSON payload in Wompi webhook", ex);
        }

        JsonNode dataNode = root.path("data");
        JsonNode signatureNode = root.path("signature");
        JsonNode propertiesNode = signatureNode.path("properties");
        JsonNode timestampNode = root.path("timestamp");

        if (dataNode.isMissingNode() || !dataNode.isObject()) {
            throw new InvalidWebhookSignatureException("Missing data object in Wompi webhook");
        }
        if (!propertiesNode.isArray() || propertiesNode.isEmpty()) {
            throw new InvalidWebhookSignatureException("Missing signature.properties in Wompi webhook");
        }
        if (timestampNode.isMissingNode() || timestampNode.isNull()) {
            throw new InvalidWebhookSignatureException("Missing timestamp in Wompi webhook");
        }

        String headerChecksum = findHeaderIgnoreCase(headers, CHECKSUM_HEADER);
        String bodyChecksum = readOptionalString(signatureNode, "checksum");
        if ((headerChecksum == null || headerChecksum.isBlank())
                && (bodyChecksum == null || bodyChecksum.isBlank())) {
            throw new InvalidWebhookSignatureException("Missing Wompi event checksum");
        }

        StringBuilder concatenated = new StringBuilder();
        for (JsonNode propertyPathNode : propertiesNode) {
            String propertyPath = propertyPathNode.asString();
            if (propertyPath == null || propertyPath.isBlank()) {
                throw new InvalidWebhookSignatureException("Blank property path in signature.properties");
            }
            JsonNode valueNode = resolvePropertyPath(dataNode, propertyPath);
            if (valueNode.isMissingNode() || valueNode.isNull() || valueNode.isContainer()) {
                throw new InvalidWebhookSignatureException(
                        "Missing or non-scalar property referenced by signature.properties: " + propertyPath);
            }
            concatenated.append(valueNode.asString());
        }

        String timestampStr = timestampNode.asString();
        concatenated.append(timestampStr);
        concatenated.append(credentials.eventsSecret());

        String expectedHex = sha256HexLower(concatenated.toString());

        if (headerChecksum != null && !headerChecksum.isBlank() && !constantTimeHexEquals(expectedHex, headerChecksum)) {
            throw new InvalidWebhookSignatureException("Wompi X-Event-Checksum verification failed");
        }
        if (bodyChecksum != null && !bodyChecksum.isBlank() && !constantTimeHexEquals(expectedHex, bodyChecksum)) {
            throw new InvalidWebhookSignatureException("Wompi signature.checksum verification failed");
        }

        return normalizeEvent(root, dataNode, timestampStr, rawBody);
    }

    private NormalizedPaymentEvent normalizeEvent(
            JsonNode root,
            JsonNode dataNode,
            String timestampStr,
            String rawBody) {
        String eventType = readRequiredString(root, "event");
        JsonNode txNode = dataNode.path("transaction");
        if (txNode.isMissingNode() || !txNode.isObject()) {
            throw new PaymentGatewayException("Missing data.transaction in Wompi webhook event: " + eventType);
        }

        String transactionId = readRequiredString(txNode, "id");
        String rawStatus = readRequiredString(txNode, "status");
        NormalizedTransactionStatus status = parseStatus(rawStatus);
        long amountInMinorUnits = readRequiredLong(txNode, "amount_in_cents");
        String currency = readRequiredString(txNode, "currency");
        String reference = readOptionalString(txNode, "reference");
        String paymentLinkId = readOptionalString(txNode, "payment_link_id");
        String paymentMethodType = readOptionalString(txNode, "payment_method_type");

        String eventKey = eventType + ":" + transactionId + ":" + status.name() + ":" + timestampStr;

        return new NormalizedPaymentEvent(
                PaymentProvider.WOMPI,
                eventKey,
                eventType,
                transactionId,
                paymentLinkId,
                reference,
                status,
                amountInMinorUnits,
                currency,
                paymentMethodType,
                rawBody);
    }

    private void validateCredentials(PaymentGatewayCredentials credentials) {
        Objects.requireNonNull(credentials, "credentials must not be null");
        if (credentials.provider() != PaymentProvider.WOMPI) {
            throw new PaymentGatewayException(
                    "Invalid credentials provider for WompiWebhookVerifier: " + credentials.provider());
        }
        if (credentials.eventsSecret() == null || credentials.eventsSecret().isBlank()) {
            throw new InvalidWebhookSignatureException("Wompi eventsSecret must be configured");
        }
    }

    private static JsonNode resolvePropertyPath(JsonNode dataNode, String path) {
        String[] segments = path.split("\\.");
        JsonNode current = dataNode;
        for (String segment : segments) {
            current = current.path(segment);
            if (current.isMissingNode()) {
                return current;
            }
        }
        return current;
    }

    private static String findHeaderIgnoreCase(Map<String, String> headers, String targetLower) {
        if (headers == null || headers.isEmpty()) {
            return null;
        }
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().toLowerCase(Locale.ROOT).equals(targetLower)) {
                return entry.getValue();
            }
        }
        return null;
    }

    private static String readRequiredString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || value.asString().isBlank()) {
            throw new PaymentGatewayException("Missing required field in Wompi webhook: " + field);
        }
        return value.asString();
    }

    private static String readOptionalString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        String text = value.asString();
        return text.isBlank() ? null : text;
    }

    private static long readRequiredLong(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || !value.isIntegralNumber()) {
            throw new PaymentGatewayException("Missing or invalid numeric field in Wompi webhook: " + field);
        }
        return value.asLong();
    }

    private static NormalizedTransactionStatus parseStatus(String rawStatus) {
        try {
            return NormalizedTransactionStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new PaymentGatewayException("Unsupported Wompi transaction status: " + rawStatus, ex);
        }
    }

    private static String sha256HexLower(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }

    private static boolean constantTimeHexEquals(String expectedLowerHex, String providedHex) {
        byte[] expectedBytes = expectedLowerHex.getBytes(StandardCharsets.UTF_8);
        byte[] providedBytes = providedHex.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expectedBytes, providedBytes);
    }
}
