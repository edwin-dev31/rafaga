package com.rafaga.backend.billing.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "billing_payment_events")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class PaymentWebhookEventEntity {

    @Id
    private UUID id;

    @Column(name = "payment_provider", nullable = false, length = 32)
    private String paymentProvider;

    @Column(name = "provider_event_key", nullable = false)
    private String providerEventKey;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "provider_transaction_id", length = 128)
    private String providerTransactionId;

    @Column(name = "provider_payment_link_id", length = 128)
    private String providerPaymentLinkId;

    @Column(name = "transaction_status", length = 32)
    private String transactionStatus;

    @Column(name = "amount_in_minor_units")
    private Long amountInMinorUnits;

    @Column(name = "currency", length = 10)
    private String currency;

    @Column(name = "charge_id")
    private UUID chargeId;

    @Column(name = "processing_result", nullable = false, length = 32)
    private String processingResult;

    @Column(name = "discrepancy_reason")
    private String discrepancyReason;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "raw_payload", nullable = false, columnDefinition = "jsonb")
    private String rawPayloadJson;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "processed_at")
    private Instant processedAt;
}
