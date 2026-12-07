package com.rafaga.backend.common.application;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;

/** Shared Resend payload and inline logo helper used by identity and billing email adapters. */
public final class ResendEmailPayloadSupport {
    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    private static final String EMAILS_PATH = "/emails";
    private static final String LOGO_CONTENT_ID = "logo-email";
    private static final String LOGO_FILENAME = "logo-email.png";
    private static final String LOGO_CID_MARKER = "cid:" + LOGO_CONTENT_ID;

    private static final Map<String, String> LOGO_CACHE = new ConcurrentHashMap<>();

    private ResendEmailPayloadSupport() {
    }

    public static String emailsEndpoint(String baseUrl) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed + EMAILS_PATH;
    }

    public static Map<String, Object> buildPayload(
            String from,
            List<String> recipients,
            String replyTo,
            String subject,
            String htmlBody,
            String textBody,
            String logoResourcePath) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("from", from);
        payload.put("to", recipients);
        if (replyTo != null && !replyTo.isBlank()) {
            payload.put("reply_to", replyTo);
        }
        payload.put("subject", subject);
        payload.put("html", htmlBody);
        payload.put("text", textBody);
        if (htmlBody != null && htmlBody.contains(LOGO_CID_MARKER)) {
            payload.put("attachments", List.of(buildLogoAttachment(logoResourcePath)));
        }
        return payload;
    }

    private static Map<String, Object> buildLogoAttachment(String logoResourcePath) {
        Map<String, Object> attachment = new LinkedHashMap<>();
        attachment.put("filename", LOGO_FILENAME);
        attachment.put("content", loadLogoBase64(logoResourcePath));
        attachment.put("content_id", LOGO_CONTENT_ID);
        return attachment;
    }

    private static String loadLogoBase64(String logoResourcePath) {
        return LOGO_CACHE.computeIfAbsent(logoResourcePath, path -> {
            try {
                byte[] bytes = new ClassPathResource(path).getContentAsByteArray();
                return Base64.getEncoder().encodeToString(bytes);
            } catch (IOException ex) {
                throw new UncheckedIOException("Failed to load email logo asset: " + path, ex);
            }
        });
    }
}
