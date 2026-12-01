package com.rafaga.backend.billing.domain.model;

import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder(buildMethodName = "internalBuild")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentWebhookEvent {

    private final UUID id;
    private final PaymentProvider paymentProvider;
    private final String providerEventKey;
    private final String eventType;
    private final String providerTransactionId;
    private final String providerPaymentLinkId;
    private final String transactionStatus;
    private final Long amountInMinorUnits;
    private final String currency;
    private final UUID chargeId;
    private final WebhookProcessingResult processingResult;
    private final String discrepancyReason;
    private final String rawPayload;
    private final Instant receivedAt;
    private final Instant processedAt;

    private void validate() {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(paymentProvider, "paymentProvider must not be null");
        Objects.requireNonNull(providerEventKey, "providerEventKey must not be null");
        Objects.requireNonNull(eventType, "eventType must not be null");
        Objects.requireNonNull(processingResult, "processingResult must not be null");
        Objects.requireNonNull(rawPayload, "rawPayload must not be null");
        Objects.requireNonNull(receivedAt, "receivedAt must not be null");
    }

    public static class PaymentWebhookEventBuilder {
        public PaymentWebhookEvent build() {
            PaymentWebhookEvent event = internalBuild();
            event.validate();
            return event;
        }
    }
}
