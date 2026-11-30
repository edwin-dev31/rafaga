package com.rafaga.backend.billing.infrastructure.resend;

import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailSender;
import com.rafaga.backend.billing.application.port.out.email.EmailDeliveryException;
import com.rafaga.backend.billing.application.port.out.email.EmailSendResult;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import java.net.http.HttpClient;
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
 * Resend transactional email adapter calling {@code POST {baseUrl}/emails}
 * with {@code Authorization: Bearer <api-key>} and {@code Idempotency-Key}.
 */
@Component
public class ResendEmailAdapter implements BillingEmailSender {

    private static final String EMAILS_PATH = "/emails";
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";

    private final BillingProperties billingProperties;
    private final RestClient restClient;
    private final ObjectMapper objectMapper;

    @Autowired
    public ResendEmailAdapter(BillingProperties billingProperties, ObjectMapper objectMapper) {
        this(billingProperties, createRestClient(billingProperties), objectMapper);
    }

    ResendEmailAdapter(
            BillingProperties billingProperties,
            RestClient restClient,
            ObjectMapper objectMapper) {
        this.billingProperties = Objects.requireNonNull(billingProperties, "billingProperties must not be null");
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper must not be null");
    }

    @Override
    public EmailSendResult send(BillingEmailMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        BillingProperties.Resend resend = billingProperties.getResend();
        if (resend.getApiKey() == null || resend.getApiKey().isBlank()) {
            throw new EmailDeliveryException("Resend API key is not configured");
        }

        String endpoint = stripTrailingSlash(resend.getBaseUrl()) + EMAILS_PATH;
        Map<String, Object> payload = buildPayload(message);

        try {
            String responseBody = restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + resend.getApiKey())
                    .header(IDEMPOTENCY_HEADER, message.getIdempotencyKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .body(String.class);

            return new EmailSendResult(extractMessageId(responseBody));
        } catch (EmailDeliveryException ex) {
            throw ex;
        } catch (RestClientException ex) {
            throw new EmailDeliveryException("Resend email delivery failed", ex);
        } catch (RuntimeException ex) {
            throw new EmailDeliveryException("Failed to parse Resend email response", ex);
        }
    }

    private Map<String, Object> buildPayload(BillingEmailMessage message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", message.getFrom());
        payload.put("to", message.getRecipients());
        payload.put("subject", message.getSubject());
        payload.put("html", message.getHtmlBody());
        payload.put("text", message.getTextBody());
        return payload;
    }

    private String extractMessageId(String responseBody) {
        if (responseBody == null || responseBody.isBlank()) {
            throw new EmailDeliveryException("Resend returned an empty response");
        }
        JsonNode root = objectMapper.readTree(responseBody);
        JsonNode idNode = root.path("id");
        if (idNode.isMissingNode() || idNode.isNull() || idNode.asString().isBlank()) {
            throw new EmailDeliveryException("Resend response did not contain message id");
        }
        return idNode.asString();
    }

    private static RestClient createRestClient(BillingProperties properties) {
        BillingProperties.Resend resend = properties.getResend();
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(resend.getConnectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(resend.getReadTimeout());
        return RestClient.builder()
                .requestFactory(requestFactory)
                .build();
    }

    private static String stripTrailingSlash(String url) {
        String trimmed = url.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
