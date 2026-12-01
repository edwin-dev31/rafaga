package com.rafaga.backend.billing.application.port.out.email;

import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class EmailTemplateInput {
    private final NotificationType notificationType;
    private final String senderEmail;
    private final List<String> recipients;
    private final String idempotencyKey;
    private final String tenantId;
    private final String tenantName;
    private final String concept;
    private final long amountCop;
    private final LocalDate dueDate;
    private final String paymentUrl;
    private final String reference;
    private final String detailNote;
}
