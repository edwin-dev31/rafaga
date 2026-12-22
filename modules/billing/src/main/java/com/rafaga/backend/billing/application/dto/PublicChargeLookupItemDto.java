package com.rafaga.backend.billing.application.dto;

import java.time.LocalDate;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * Minimal summary of a payable charge returned by the public lookup endpoint.
 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PublicChargeLookupItemDto {
    private final String reference;
    private final String tenantName;
    private final String concept;
    private final long amountCop;
    private final String currency;
    private final LocalDate dueDate;
    private final String status;
    private final String paymentProvider;
    private final String paymentUrl;
}
