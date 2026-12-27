package com.rafaga.backend.infrastructure.alerts;

import java.util.List;

/** Port for delivering operational backend alerts via email. */
public interface OperationalAlertSender {
    void send(AlertEmail email);

    record AlertEmail(
            String from,
            List<String> recipients,
            String subject,
            String htmlBody,
            String textBody,
            String idempotencyKey) {
    }
}
