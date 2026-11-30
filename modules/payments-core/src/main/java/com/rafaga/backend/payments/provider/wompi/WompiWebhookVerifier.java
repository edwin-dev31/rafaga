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
        JsonNode root = parsePayload(rawBody);
        String timestampStr = verifySignature(root, headers, credentials.eventsSecret());
        return normalizeEvent(root, root.path("data"), timestampStr, rawBody);
    }

    private JsonNode parsePayload(String rawBody) {
        if (rawBody == null || rawBody.isBlank()) {
            throw new InvalidWebhookSignatureException("Wompi webhook body must not be empty");
        }
        try {
            return objectMapper.readTree(rawBody);
        } catch (RuntimeException ex) {
            throw new InvalidWebhookSignatureException("Invalid JSON payload in Wompi webhook", ex);
        }
    }

    private String verifySignature(JsonNode root, Map<String, String> headers, String eventsSecret) {
        JsonNode dataNode = requireObjectNode(root, "data");
        JsonNode signatureNode = root.path("signature");
        JsonNode propertiesNode = requirePropertiesArray(signatureNode);
        String timestampStr = requireTimestamp(root);

        String headerChecksum = findHeaderIgnoreCase(headers, CHECKSUM_HEADER);
        String bodyChecksum = readOptionalString(signatureNode, "checksum");
        if (isBlank(headerChecksum) && isBlank(bodyChecksum)) {
            throw new InvalidWebhookSignatureException("Missing Wompi event checksum");
        }

        String expectedHex = computeExpectedChecksum(dataNode, propertiesNode, timestampStr, eventsSecret);
        assertChecksumMatches(expectedHex, headerChecksum, "X-Event-Checksum");
        assertChecksumMatches(expectedHex, bodyChecksum, "signature.checksum");
        return timestampStr;
    }

    private String computeExpectedChecksum(
            JsonNode dataNode,
            JsonNode propertiesNode,
            String timestampStr,
            String eventsSecret) {
        StringBuilder concatenated = new StringBuilder();
        for (JsonNode propertyPathNode : propertiesNode) {
            String propertyPath = propertyPathNode.asString();
            if (isBlank(propertyPath)) {
                throw new InvalidWebhookSignatureException("Blank property path in signature.properties");
            }
            JsonNode valueNode = resolvePropertyPath(dataNode, propertyPath);
            if (valueNode.isMissingNode() || valueNode.isNull() || valueNode.isContainer()) {
                throw new InvalidWebhookSignatureException(
                        "Missing or non-scalar property referenced by signature.properties: " + propertyPath);
            }
            concatenated.append(valueNode.asString());
        }
        concatenated.append(timestampStr).append(eventsSecret);
        return sha256HexLower(concatenated.toString());
    }

    private static void assertChecksumMatches(String expectedHex, String providedHex, String sourceName) {
        if (!isBlank(providedHex) && !constantTimeHexEquals(expectedHex, providedHex)) {
            throw new InvalidWebhookSignatureException("Wompi " + sourceName + " verification failed");
        }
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
        NormalizedTransactionStatus status = parseStatus(readRequiredString(txNode, "status"));
        String eventKey = eventType + ":" + transactionId + ":" + status.name() + ":" + timestampStr;

        return new NormalizedPaymentEvent(
                PaymentProvider.WOMPI,
                eventKey,
                eventType,
                transactionId,
                readOptionalString(txNode, "payment_link_id"),
                readOptionalString(txNode, "reference"),
                status,
                readRequiredLong(txNode, "amount_in_cents"),
                readRequiredString(txNode, "currency"),
                readOptionalString(txNode, "payment_method_type"),
                rawBody);
    }

    private void validateCredentials(PaymentGatewayCredentials credentials) {
        Objects.requireNonNull(credentials, "credentials must not be null");
        if (credentials.provider() != PaymentProvider.WOMPI) {
            throw new PaymentGatewayException(
                    "Invalid credentials provider for WompiWebhookVerifier: " + credentials.provider());
        }
        if (isBlank(credentials.eventsSecret())) {
            throw new InvalidWebhookSignatureException("Wompi eventsSecret must be configured");
        }
    }

    private static JsonNode requireObjectNode(JsonNode parent, String field) {
        JsonNode node = parent.path(field);
        if (node.isMissingNode() || !node.isObject()) {
            throw new InvalidWebhookSignatureException("Missing " + field + " object in Wompi webhook");
        }
        return node;
    }

    private static JsonNode requirePropertiesArray(JsonNode signatureNode) {
        JsonNode propertiesNode = signatureNode.path("properties");
        if (!propertiesNode.isArray() || propertiesNode.isEmpty()) {
            throw new InvalidWebhookSignatureException("Missing signature.properties in Wompi webhook");
        }
        return propertiesNode;
    }

    private static String requireTimestamp(JsonNode root) {
        JsonNode timestampNode = root.path("timestamp");
        if (timestampNode.isMissingNode() || timestampNode.isNull()) {
            throw new InvalidWebhookSignatureException("Missing timestamp in Wompi webhook");
        }
        return timestampNode.asString();
    }

    private static JsonNode resolvePropertyPath(JsonNode dataNode, String path) {
        JsonNode current = dataNode;
        for (String segment : path.split("\\.")) {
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

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
