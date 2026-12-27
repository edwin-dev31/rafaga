package com.rafaga.backend.infrastructure.alerts;

import com.rafaga.backend.common.application.ResendEmailPayloadSupport;
import java.net.http.HttpClient;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Sends operational alert emails via Resend with short timeouts and fail-safe logging. */
@Component
@EnableConfigurationProperties(OperationalAlertProperties.class)
public class ResendOperationalAlertSender implements OperationalAlertSender {
    private static final Logger log = LoggerFactory.getLogger(ResendOperationalAlertSender.class);

    private final OperationalAlertProperties properties;
    private final RestClient restClient;

    @Autowired
    public ResendOperationalAlertSender(OperationalAlertProperties properties) {
        this(properties, createRestClient(properties));
    }

    ResendOperationalAlertSender(OperationalAlertProperties properties, RestClient restClient) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.restClient = Objects.requireNonNull(restClient, "restClient must not be null");
    }

    @Override
    public void send(AlertEmail email) {
        Objects.requireNonNull(email, "email must not be null");
        String apiKey = properties.getResendApiKey();
        if (apiKey == null || apiKey.isBlank()) {
            log.warn("event=ops.alert.email outcome=SKIPPED reason=resend_api_key_not_configured");
            return;
        }
        if (email.recipients() == null || email.recipients().isEmpty()) {
            log.warn("event=ops.alert.email outcome=SKIPPED reason=no_recipients_configured");
            return;
        }
        String endpoint = ResendEmailPayloadSupport.emailsEndpoint(properties.getResendBaseUrl());
        Map<String, Object> payload = ResendEmailPayloadSupport.buildPayload(
                email.from(),
                email.recipients(),
                null,
                email.subject(),
                email.htmlBody(),
                email.textBody(),
                null);
        try {
            restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .header(ResendEmailPayloadSupport.IDEMPOTENCY_HEADER, email.idempotencyKey())
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            log.info("event=ops.alert.email outcome=SENT recipientCount={}", email.recipients().size());
        } catch (RestClientException ex) {
            log.warn("event=ops.alert.email outcome=FAILED reason={}", ex.getClass().getSimpleName());
        }
    }

    private static RestClient createRestClient(OperationalAlertProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.getReadTimeout());
        return RestClient.builder().requestFactory(requestFactory).build();
    }
}
