package com.rafaga.backend.billing.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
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
@Table(name = "billing_charges")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingChargeEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 64)
    private String tenantId;

    @Column(name = "billing_profile_id", nullable = false)
    private UUID billingProfileId;

    @Column(name = "charge_type", nullable = false, length = 32)
    private String chargeType;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "billing_period", length = 7)
    private String billingPeriod;

    @Column(name = "concept", nullable = false)
    private String concept;

    @Column(name = "amount_cop", nullable = false)
    private long amountCop;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "issue_date", nullable = false)
    private LocalDate issueDate;

    @Column(name = "due_date", nullable = false)
    private LocalDate dueDate;

    @Column(name = "reference", nullable = false, unique = true, length = 100)
    private String reference;

    @Column(name = "payment_provider", nullable = false, length = 32)
    private String paymentProvider;

    @Column(name = "provider_payment_link_id", length = 128)
    private String providerPaymentLinkId;

    @Column(name = "provider_payment_url")
    private String providerPaymentUrl;

    @Column(name = "provider_payment_key", length = 128)
    private String providerPaymentKey;

    @Column(name = "provider_qr_expires_at")
    private Instant providerQrExpiresAt;

    @Column(name = "provider_transaction_id", length = 128)
    private String providerTransactionId;

    @Column(name = "payment_method_type", length = 64)
    private String paymentMethodType;

    @Column(name = "paid_at")
    private Instant paidAt;

    @Column(name = "overdue_at")
    private Instant overdueAt;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason")
    private String cancelReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
