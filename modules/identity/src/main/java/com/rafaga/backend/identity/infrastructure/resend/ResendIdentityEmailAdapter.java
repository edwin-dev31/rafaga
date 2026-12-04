package com.rafaga.backend.identity.infrastructure.resend;

import com.rafaga.backend.identity.application.port.IdentityEmailSender;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class ResendIdentityEmailAdapter implements IdentityEmailSender {
    private static final Logger log = LoggerFactory.getLogger(ResendIdentityEmailAdapter.class);
    private static final String EMAILS_PATH = "/emails";
    private static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final String LOGO_CONTENT_ID = "logo-email";
    private static final String LOGO_FILENAME = "logo-email.png";
    private static final String LOGO_RESOURCE_PATH = "templates/identity/assets/logo-email.png";
    private static final String LOGO_CID_MARKER = "cid:" + LOGO_CONTENT_ID;

    private final PasswordResetProperties properties;
    private final RestClient restClient;
    private volatile String cachedLogoBase64;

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
        String endpoint = stripTrailingSlash(properties.getResendBaseUrl()) + EMAILS_PATH;
        Map<String, Object> payload = buildPayload(message);
        try {
            restClient.post()
                    .uri(endpoint)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .header(IDEMPOTENCY_HEADER, message.idempotencyKey())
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

    private Map<String, Object> buildPayload(IdentityEmailMessage message) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", message.from());
        payload.put("to", List.of(message.to()));
        if (message.replyTo() != null && !message.replyTo().isBlank()) {
            payload.put("reply_to", message.replyTo());
        }
        payload.put("subject", message.subject());
        payload.put("html", message.htmlBody());
        payload.put("text", message.textBody());
        if (message.htmlBody() != null && message.htmlBody().contains(LOGO_CID_MARKER)) {
            payload.put("attachments", List.of(buildLogoAttachment()));
        }
        return payload;
    }

    private Map<String, Object> buildLogoAttachment() {
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("filename", LOGO_FILENAME);
        attachment.put("content", loadLogoBase64());
        attachment.put("content_id", LOGO_CONTENT_ID);
        return attachment;
    }

    private String loadLogoBase64() {
        String cached = cachedLogoBase64;
        if (cached != null) {
            return cached;
        }
        try {
            byte[] bytes = new ClassPathResource(LOGO_RESOURCE_PATH).getContentAsByteArray();
            String encoded = Base64.getEncoder().encodeToString(bytes);
            cachedLogoBase64 = encoded;
            return encoded;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load email logo asset: " + LOGO_RESOURCE_PATH, ex);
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

    private static String stripTrailingSlash(String url) {
        return url != null && url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
