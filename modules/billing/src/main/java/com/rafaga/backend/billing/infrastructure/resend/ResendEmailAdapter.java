package com.rafaga.backend.billing.infrastructure.resend;

import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailSender;
import com.rafaga.backend.billing.application.port.out.email.EmailDeliveryException;
import com.rafaga.backend.billing.application.port.out.email.EmailSendResult;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import com.rafaga.backend.common.application.ResendEmailPayloadSupport;
import java.io.UncheckedIOException;
import java.net.http.HttpClient;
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
 * with {@code Authorization: Bearer <api-key>}, {@code Idempotency-Key},
 * and inline CID attachment support for the embedded Ráfaga logo.
 */
@Component
public class ResendEmailAdapter implements BillingEmailSender {

    private static final String LOGO_RESOURCE_PATH = "templates/billing/assets/logo-email.png";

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

        String endpoint = ResendEmailPayloadSupport.emailsEndpoint(resend.getBaseUrl());
        Map<String, Object> payload;
        try {
            payload = ResendEmailPayloadSupport.buildPayload(
                    message.getFrom(),
                    message.getRecipients(),
                    null,
                    message.getSubject(),
                    message.getHtmlBody(),
                    message.getTextBody(),
                    LOGO_RESOURCE_PATH);
        } catch (UncheckedIOException ex) {
            throw new EmailDeliveryException("Failed to load embedded billing logo: " + LOGO_RESOURCE_PATH, ex);
        }

        try {
            String responseBody = restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + resend.getApiKey())
                    .header(ResendEmailPayloadSupport.IDEMPOTENCY_HEADER, message.getIdempotencyKey())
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
}
