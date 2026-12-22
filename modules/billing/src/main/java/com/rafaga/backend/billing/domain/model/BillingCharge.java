package com.rafaga.backend.billing.domain.model;

import static com.rafaga.backend.billing.domain.model.vo.BillingPreconditions.requireNonBlank;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/**
 * Provider-agnostic billing charge whose financial terms (amountCop, currency,
 * dueDate, reference, provider link) are frozen at issuance and never mutated afterward.
 */
@Getter
@Builder(buildMethodName = "internalBuild")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingCharge {

    public static final String CURRENCY_COP = "COP";

    private final UUID id;
    private final String tenantId;
    private final UUID billingProfileId;
    private final ChargeType chargeType;
    private ChargeStatus status;
    private final String billingPeriod;
    private final String concept;
    private final long amountCop;
    private String currency;
    private final LocalDate issueDate;
    private final LocalDate dueDate;
    private final String reference;
    private final PaymentProvider paymentProvider;
    private final String providerPaymentLinkId;
    private final String providerPaymentUrl;
    private String providerPaymentKey;
    private Instant providerQrExpiresAt;
    private String providerTransactionId;
    private String paymentMethodType;
    private Instant paidAt;
    private Instant overdueAt;
    private Instant cancelledAt;
    private String cancelReason;
    private final Instant createdAt;
    private final String createdBy;
    private Instant updatedAt;

    public long amountInMinorUnits() {
        return Math.multiplyExact(amountCop, 100L);
    }

    public boolean isResendable() {
        return status == ChargeStatus.PENDING || status == ChargeStatus.OVERDUE;
    }

    public void refreshPaymentCollection(String paymentKey, Instant qrExpiresAt, Instant refreshedAt) {
        if (!isResendable()) {
            throw new IllegalStateException("Cannot refresh payment collection in status: " + status);
        }
        if (paymentKey != null && !paymentKey.isBlank()) {
            this.providerPaymentKey = paymentKey;
        }
        if (qrExpiresAt != null) {
            this.providerQrExpiresAt = qrExpiresAt;
        }
        this.updatedAt = Objects.requireNonNull(refreshedAt, "refreshedAt must not be null");
    }

    public void markPaid(String transactionId, String methodType, Instant paidTimestamp) {
        if (!status.canTransitionTo(ChargeStatus.PAID)) {
            throw new IllegalStateException("Cannot mark charge as PAID from status: " + status);
        }
        this.status = ChargeStatus.PAID;
        this.providerTransactionId = requireNonBlank(transactionId, "providerTransactionId");
        this.paymentMethodType = methodType;
        this.paidAt = Objects.requireNonNull(paidTimestamp, "paidAt must not be null");
        this.updatedAt = paidTimestamp;
    }

    public void markOverdue(Instant overdueTimestamp) {
        if (!status.canTransitionTo(ChargeStatus.OVERDUE)) {
            throw new IllegalStateException("Cannot mark charge as OVERDUE from status: " + status);
        }
        this.status = ChargeStatus.OVERDUE;
        this.overdueAt = Objects.requireNonNull(overdueTimestamp, "overdueAt must not be null");
        this.updatedAt = overdueTimestamp;
    }

    public void cancel(String reason, Instant cancelledTimestamp) {
        if (!status.canTransitionTo(ChargeStatus.CANCELLED)) {
            throw new BillingException(
                    BillingErrorCode.BILLING_CHARGE_NOT_CANCELLABLE,
                    "Charge cannot be cancelled in status: " + status);
        }
        this.status = ChargeStatus.CANCELLED;
        this.cancelReason = reason;
        this.cancelledAt = Objects.requireNonNull(cancelledTimestamp, "cancelledAt must not be null");
        this.updatedAt = cancelledTimestamp;
    }

    private void validate() {
        Objects.requireNonNull(id, "id must not be null");
        requireNonBlank(tenantId, "tenantId");
        Objects.requireNonNull(billingProfileId, "billingProfileId must not be null");
        Objects.requireNonNull(chargeType, "chargeType must not be null");
        Objects.requireNonNull(status, "status must not be null");
        validateBillingPeriod();
        requireNonBlank(concept, "concept");
        validateMoneyTerms();
        Objects.requireNonNull(issueDate, "issueDate must not be null");
        Objects.requireNonNull(dueDate, "dueDate must not be null");
        requireNonBlank(reference, "reference");
        Objects.requireNonNull(paymentProvider, "paymentProvider must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        requireNonBlank(createdBy, "createdBy");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    private void validateBillingPeriod() {
        if (chargeType == ChargeType.MONTHLY && (billingPeriod == null || billingPeriod.isBlank())) {
            throw new IllegalArgumentException("billingPeriod is required for MONTHLY charges");
        }
        if (chargeType != ChargeType.MONTHLY && billingPeriod != null) {
            throw new IllegalArgumentException("billingPeriod must be null for non-MONTHLY charges");
        }
    }

    private void validateMoneyTerms() {
        if (amountCop <= 0) {
            throw new IllegalArgumentException("amountCop must be positive");
        }
        if (currency == null) {
            this.currency = CURRENCY_COP;
        } else if (!CURRENCY_COP.equals(currency)) {
            throw new IllegalArgumentException(
                    "Unsupported currency for billing charge (only COP allowed): " + currency);
        }
    }

    public static class BillingChargeBuilder {
        public BillingCharge build() {
            BillingCharge charge = internalBuild();
            charge.validate();
            return charge;
        }
    }
}
