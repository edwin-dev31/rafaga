package com.rafaga.backend.identity.infrastructure.resend;

import com.rafaga.backend.common.application.ResendEmailPayloadSupport;
import com.rafaga.backend.identity.application.port.IdentityEmailSender;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class ResendIdentityEmailAdapter implements IdentityEmailSender {
    private static final Logger log = LoggerFactory.getLogger(ResendIdentityEmailAdapter.class);
    private static final String LOGO_RESOURCE_PATH = "templates/identity/assets/logo-email.png";

    private final PasswordResetProperties properties;
    private final RestClient restClient;

    @Autowired
    public ResendIdentityEmailAdapter(PasswordResetProperties properties) {
        this(properties, createRestClient(properties));
    }

    ResendIdentityEmailAdapter(PasswordResetProperties properties, RestClient restClient) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
    }

    @Override
    public void send(IdentityEmailMessage message) {
        Objects.requireNonNull(message, "message must not be null");
        String apiKey = properties.getResendApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("event=identity.email outcome=SKIPPED reason=resend_api_key_not_configured");
            return;
        }
        String endpoint = ResendEmailPayloadSupport.emailsEndpoint(properties.getResendBaseUrl());
        Map<String, Object> payload = ResendEmailPayloadSupport.buildPayload(
                message.from(),
                List.of(message.to()),
                message.replyTo(),
                message.subject(),
                message.htmlBody(),
                message.textBody(),
                LOGO_RESOURCE_PATH);
        try {
            restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .header(ResendEmailPayloadSupport.IDEMPOTENCY_HEADER, message.idempotencyKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            log.info("event=identity.email outcome=SENT");
        } catch (RestClientException ex) {
            log.warn("event=identity.email outcome=FAILED reason={}", ex.getClass().getSimpleName());
            throw new IllegalStateException("Failed to send password reset email via Resend", ex);
        }
    }

    private static RestClient createRestClient(PasswordResetProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
