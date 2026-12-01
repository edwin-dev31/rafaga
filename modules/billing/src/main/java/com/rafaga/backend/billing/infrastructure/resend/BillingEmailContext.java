package com.rafaga.backend.billing.infrastructure.resend;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingEmailContext {
    private final String tenantId;
    private final String tenantName;
    private final String concept;
    private final long amountCop;
    private final LocalDate dueDate;
    private final String paymentUrl;
    private final String reference;
    private final String detailNote;
}
