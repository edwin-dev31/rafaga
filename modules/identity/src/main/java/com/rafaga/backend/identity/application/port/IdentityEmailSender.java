package com.rafaga.backend.identity.application.port;

public interface IdentityEmailSender {
    void send(IdentityEmailMessage message);

    record IdentityEmailMessage(
            String from,
            String replyTo,
            String to,
            String subject,
            String htmlBody,
            String textBody,
            String idempotencyKey) {
    }
}
