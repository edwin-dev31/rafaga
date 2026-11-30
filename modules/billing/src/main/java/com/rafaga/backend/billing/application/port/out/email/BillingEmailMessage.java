package com.rafaga.backend.billing.application.port.out.email;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingEmailMessage {
    private final String from;
    private final List<String> recipients;
    private final String subject;
    private final String htmlBody;
    private final String textBody;
    private final String idempotencyKey;
}
