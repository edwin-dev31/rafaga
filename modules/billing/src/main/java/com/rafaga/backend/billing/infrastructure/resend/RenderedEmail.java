package com.rafaga.backend.billing.infrastructure.resend;

public record RenderedEmail(
        String subject,
        String htmlBody,
        String textBody) {
}
