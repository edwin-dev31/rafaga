package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentWebhookEventDto {
    private final UUID id;
    private final String paymentProvider;
    private final String eventType;
    private final String providerTransactionId;
    private final String transactionStatus;
    private final Long amountInMinorUnits;
    private final String currency;
    private final String processingResult;
    private final String discrepancyReason;
    private final Instant receivedAt;
    private final Instant processedAt;

    public static PaymentWebhookEventDto from(PaymentWebhookEvent event) {
        return PaymentWebhookEventDto.builder()
                .id(event.getId())
                .paymentProvider(event.getPaymentProvider().name())
                .eventType(event.getEventType())
                .providerTransactionId(event.getProviderTransactionId())
                .transactionStatus(event.getTransactionStatus())
                .amountInMinorUnits(event.getAmountInMinorUnits())
                .currency(event.getCurrency())
                .processingResult(event.getProcessingResult().name())
                .discrepancyReason(event.getDiscrepancyReason())
                .receivedAt(event.getReceivedAt())
                .processedAt(event.getProcessedAt())
                .build();
    }
}
