package com.rafaga.backend.billing.application.dto;

import java.time.Instant;
import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * Minimal, privacy-safe payment view exposed publicly to the dedicated payment portal
 * ({@code pay.rafaga.app}) for a specific charge reference.
 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PublicPaymentInfoDto {
    private final String reference;
    private final String tenantName;
    private final String concept;
    private final long amountCop;
    private final String currency;
    private final LocalDate issueDate;
    private final LocalDate dueDate;
    private final String status;
    private final String paymentProvider;
    private final String paymentUrl;
    private final String paymentKey;
    private final String qrCodeDataUri;
    private final Instant qrExpiresAt;
    private final Instant paidAt;
}
