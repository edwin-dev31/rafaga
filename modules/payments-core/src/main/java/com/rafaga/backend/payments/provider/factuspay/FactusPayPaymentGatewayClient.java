package com.rafaga.backend.payments.provider.factuspay;

import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentCollectionQueryClient;
import com.rafaga.backend.payments.spi.port.PaymentGatewayClient;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Stateless FactusPay Collections client validated against FactusPay's official API:
 * <ul>
 *   <li>{@code POST {baseUrl}/v1/collections} with {@code Authorization: Bearer <token>}</li>
 *   <li>{@code GET {baseUrl}/v1/collections/{referenceCode}} with {@code Authorization: Bearer <token>}</li>
 * </ul>
 * <p>FactusPay does not host a web checkout page; it returns a Bre-B key and Base64 QR image.
 * The returned {@code paymentUrl} points to Rafaga's configured public payment portal
 * ({@code {checkoutBaseUrl}/{referenceCode}}).</p>
 */
@Component
public class FactusPayPaymentGatewayClient implements PaymentGatewayClient, PaymentCollectionQueryClient {

    private static final String COLLECTIONS_PATH = "/v1/collections";
    private static final String CURRENCY_COP = "COP";
    private static final int MAX_REFERENCE_LENGTH = 100;
    private static final long MIN_AMOUNT_MINOR_UNITS = 100_000L;       // $1,000 COP
    private static final long MAX_AMOUNT_MINOR_UNITS = 1_210_000_000L; // $12,100,000 COP
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public FactusPayPaymentGatewayClient(ObjectMapper objectMapper) {
        this(createDefaultRestClient(DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT), objectMapper);
    }

    FactusPayPaymentGatewayClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.FACTUS_PAY;
    }

    @Override
    public PaymentLinkResult createPaymentLink(
            PaymentGatewayCredentials credentials,
            CreatePaymentLinkRequest request) {
        validateCredentials(credentials, true);
        Objects.requireNonNull(request, "request must not be null");
        validateCreateRequest(request);

        String endpoint = stripTrailingSlash(credentials.baseUrl()) + COLLECTIONS_PATH;
        Map<String, Object> payload = buildCreatePayload(request);

        try {
            String responseBody = restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.privateKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);

            if (responseBody == null || responseBody.isBlank()) {
                throw new PaymentGatewayException("FactusPay returned an empty response when creating collection");
            }

            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || !data.isObject()) {
                throw new PaymentGatewayException("FactusPay response did not contain data object");
            }

            String referenceCode = readRequiredString(data, "reference_code");
            String brebKey = readOptionalString(data, "breb_key");
            String qr = readOptionalString(data, "qr");
            Instant expiresAt = FactusPayTimestampParser.parseOptional(readOptionalString(data, "qr_expires_at"));
            String paymentUrl = stripTrailingSlash(credentials.checkoutBaseUrl())
                    + "/" + URLEncoder.encode(referenceCode, StandardCharsets.UTF_8);

            return new PaymentLinkResult(
                    PaymentProvider.FACTUS_PAY,
                    referenceCode,
                    paymentUrl,
                    brebKey,
                    qr,
                    expiresAt);
        } catch (PaymentGatewayException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new PaymentGatewayException("Failed to create collection with FactusPay", ex);
        } catch (RuntimeException ex) {
            throw new PaymentGatewayException("Failed to parse FactusPay collection response", ex);
        }
    }

    @Override
    public PaymentCollectionStatus getCollection(PaymentGatewayCredentials credentials, String reference) {
        validateCredentials(credentials, false);
        if (reference == null || reference.isBlank()) {
            throw new PaymentGatewayException("FactusPay reference must not be blank");
        }

        String encodedRef = URLEncoder.encode(reference.trim(), StandardCharsets.UTF_8);
        String endpoint = stripTrailingSlash(credentials.baseUrl()) + COLLECTIONS_PATH + "/" + encodedRef;

        try {
            String responseBody = restClient.get()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + credentials.privateKey())
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);

            if (responseBody == null || responseBody.isBlank()) {
                throw new PaymentGatewayException("FactusPay returned an empty response when querying collection");
            }

            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode data = root.path("data");
            if (data.isMissingNode() || !data.isObject()) {
                throw new PaymentGatewayException("FactusPay query response did not contain data object");
            }

            String referenceCode = readRequiredString(data, "reference_code");
            NormalizedTransactionStatus status = parseStatus(readRequiredString(data, "status"));
            long amountInMinorUnits = parseCopAmountToMinorUnits(data.path("amount"));
            String brebKey = readOptionalString(data, "breb_key");
            String qr = readOptionalString(data, "qr");
            Instant expiresAt = FactusPayTimestampParser.parseOptional(readOptionalString(data, "qr_expires_at"));
            Instant collectedAt = FactusPayTimestampParser.parseOptional(readOptionalString(data, "collected_at"));

            JsonNode payer = data.path("payer");
            String payerName = payer.isObject() ? readOptionalString(payer, "name") : null;
            String payerDocType = payer.isObject() ? readOptionalString(payer, "document_type") : null;
            String payerDocNumber = payer.isObject() ? readOptionalString(payer, "document_number") : null;

            return new PaymentCollectionStatus(
                    PaymentProvider.FACTUS_PAY,
                    referenceCode,
                    status,
                    amountInMinorUnits,
                    CURRENCY_COP,
                    brebKey,
                    qr,
                    expiresAt,
                    collectedAt,
                    payerName,
                    payerDocType,
                    payerDocNumber);
        } catch (PaymentGatewayException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new PaymentGatewayException("Failed to query collection with FactusPay", ex);
        } catch (RuntimeException ex) {
            throw new PaymentGatewayException("Failed to parse FactusPay collection query response", ex);
        }
    }

    private void validateCreateRequest(CreatePaymentLinkRequest request) {
        if (!CURRENCY_COP.equalsIgnoreCase(request.currency())) {
            throw new PaymentGatewayException("FactusPay only supports COP currency, received: " + request.currency());
        }
        if (request.reference() == null || request.reference().isBlank()) {
            throw new PaymentGatewayException("FactusPay requires a non-blank reference_code");
        }
        if (request.reference().length() > MAX_REFERENCE_LENGTH) {
            throw new PaymentGatewayException(
                    "FactusPay reference_code exceeds maximum length of " + MAX_REFERENCE_LENGTH + " characters");
        }
        if (request.amountInMinorUnits() < MIN_AMOUNT_MINOR_UNITS
                || request.amountInMinorUnits() > MAX_AMOUNT_MINOR_UNITS) {
            throw new PaymentGatewayException(
                    "FactusPay amount must be between $1,000 COP and $12,100,000 COP");
        }
    }

    private Map<String, Object> buildCreatePayload(CreatePaymentLinkRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("reference_code", request.reference());
        if (request.amountInMinorUnits() % 100L == 0L) {
            payload.put("amount", request.amountInMinorUnits() / 100L);
        } else {
            payload.put("amount", BigDecimal.valueOf(request.amountInMinorUnits(), 2));
        }
        if (request.expirationSeconds() != null) {
            payload.put("expiration", request.expirationSeconds());
        }
        return payload;
    }

    private void validateCredentials(PaymentGatewayCredentials credentials, boolean requireCheckoutBaseUrl) {
        Objects.requireNonNull(credentials, "credentials must not be null");
        if (credentials.provider() != PaymentProvider.FACTUS_PAY) {
            throw new PaymentGatewayException(
                    "Invalid credentials provider for FactusPayPaymentGatewayClient: " + credentials.provider());
        }
        if (credentials.baseUrl() == null || credentials.baseUrl().isBlank()) {
            throw new PaymentGatewayException("FactusPay baseUrl must be configured");
        }
        if (requireCheckoutBaseUrl
                && (credentials.checkoutBaseUrl() == null || credentials.checkoutBaseUrl().isBlank())) {
            throw new PaymentGatewayException("FactusPay checkoutBaseUrl must be configured");
        }
        if (credentials.privateKey() == null || credentials.privateKey().isBlank()) {
            throw new PaymentGatewayException("FactusPay API token must be configured");
        }
    }

    static NormalizedTransactionStatus parseStatus(String rawStatus) {
        return switch (rawStatus.trim().toLowerCase(Locale.ROOT)) {
            case "paid" -> NormalizedTransactionStatus.APPROVED;
            case "ready" -> NormalizedTransactionStatus.PENDING;
            case "failed" -> NormalizedTransactionStatus.DECLINED;
            default -> throw new PaymentGatewayException("Unsupported FactusPay collection status: " + rawStatus);
        };
    }

    static long parseCopAmountToMinorUnits(JsonNode amountNode) {
        if (amountNode == null || amountNode.isMissingNode() || amountNode.isNull()) {
            throw new PaymentGatewayException("Missing amount field in FactusPay response");
        }
        try {
            BigDecimal cop = amountNode.isNumber()
                    ? amountNode.decimalValue()
                    : new BigDecimal(amountNode.asString().trim());
            BigDecimal minor = cop.movePointRight(2).setScale(0, RoundingMode.UNNECESSARY);
            long value = minor.longValueExact();
            if (value <= 0) {
                throw new PaymentGatewayException("FactusPay amount must be positive");
            }
            return value;
        } catch (ArithmeticException | NumberFormatException ex) {
            throw new PaymentGatewayException("Invalid numeric amount in FactusPay response: " + amountNode, ex);
        }
    }

    private static String readRequiredString(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull() || value.asString().isBlank()) {
            throw new PaymentGatewayException("Missing required field in FactusPay response: " + field);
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

    private static String stripTrailingSlash(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    private static RestClient createDefaultRestClient(Duration connectTimeout, Duration readTimeout) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }
}
