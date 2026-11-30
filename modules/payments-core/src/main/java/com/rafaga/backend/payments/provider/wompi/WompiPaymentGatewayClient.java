package com.rafaga.backend.payments.provider.wompi;

import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentGatewayClient;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.LinkedHashMap;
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
 * Stateless Wompi Payment Links client validated against Wompi's official API:
 * {@code POST {baseUrl}/v1/payment_links} with {@code Authorization: Bearer <private_key>}.
 */
@Component
public class WompiPaymentGatewayClient implements PaymentGatewayClient {

    private static final String PAYMENT_LINKS_PATH = "/v1/payment_links";
    private static final int MAX_WOMPI_SKU_LENGTH = 36;
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final Duration DEFAULT_READ_TIMEOUT = Duration.ofSeconds(10);

    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public WompiPaymentGatewayClient(ObjectMapper objectMapper) {
        this(createDefaultRestClient(DEFAULT_CONNECT_TIMEOUT, DEFAULT_READ_TIMEOUT), objectMapper);
    }

    WompiPaymentGatewayClient(RestClient restClient, ObjectMapper objectMapper) {
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public PaymentProvider provider() {
        return PaymentProvider.WOMPI;
    }

    @Override
    public PaymentLinkResult createPaymentLink(
            PaymentGatewayCredentials credentials,
            CreatePaymentLinkRequest request) {
        validateCredentials(credentials);
        Objects.requireNonNull(request, "request must not be null");

        if (request.reference() != null && !request.reference().isBlank()
                && request.reference().length() > MAX_WOMPI_SKU_LENGTH) {
            throw new PaymentGatewayException(
                    "Wompi payment link sku exceeds maximum length of " + MAX_WOMPI_SKU_LENGTH + " characters");
        }

        String endpoint = stripTrailingSlash(credentials.baseUrl()) + PAYMENT_LINKS_PATH;
        Map<String, Object> payload = buildRequestPayload(request);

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
                throw new PaymentGatewayException("Wompi returned an empty response when creating payment link");
            }

            JsonNode root = objectMapper.readTree(responseBody);
            JsonNode idNode = root.path("data").path("id");
            if (idNode.isMissingNode() || idNode.isNull() || idNode.asString().isBlank()) {
                throw new PaymentGatewayException("Wompi response did not contain data.id for payment link");
            }

            String linkId = idNode.asString();
            String paymentUrl = stripTrailingSlash(credentials.checkoutBaseUrl()) + "/" + linkId;
            return new PaymentLinkResult(PaymentProvider.WOMPI, linkId, paymentUrl);
        } catch (PaymentGatewayException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new PaymentGatewayException("Failed to create payment link with Wompi", ex);
        } catch (RuntimeException ex) {
            throw new PaymentGatewayException("Failed to parse Wompi payment link response", ex);
        }
    }

    private Map<String, Object> buildRequestPayload(CreatePaymentLinkRequest request) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("name", request.name());
        payload.put("description", request.description());
        payload.put("single_use", request.singleUse());
        payload.put("collect_shipping", request.collectShipping());
        payload.put("currency", request.currency());
        payload.put("amount_in_cents", request.amountInMinorUnits());
        if (request.reference() != null && !request.reference().isBlank()) {
            payload.put("sku", request.reference());
        }
        return payload;
    }

    private void validateCredentials(PaymentGatewayCredentials credentials) {
        Objects.requireNonNull(credentials, "credentials must not be null");
        if (credentials.provider() != PaymentProvider.WOMPI) {
            throw new PaymentGatewayException(
                    "Invalid credentials provider for WompiPaymentGatewayClient: " + credentials.provider());
        }
        if (credentials.baseUrl() == null || credentials.baseUrl().isBlank()) {
            throw new PaymentGatewayException("Wompi baseUrl must be configured");
        }
        if (credentials.checkoutBaseUrl() == null || credentials.checkoutBaseUrl().isBlank()) {
            throw new PaymentGatewayException("Wompi checkoutBaseUrl must be configured");
        }
        if (credentials.privateKey() == null || credentials.privateKey().isBlank()) {
            throw new PaymentGatewayException("Wompi privateKey must be configured");
        }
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
