package com.rafaga.backend.billing.domain.model;

import static com.rafaga.backend.billing.domain.model.vo.BillingPreconditions.requireNonBlank;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.vo.CommercialTerms;
import com.rafaga.backend.billing.domain.model.vo.SubscriptionActivation;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder(buildMethodName = "internalBuild")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingProfile {

    private final UUID id;
    private final String tenantId;
    private String tenantNameSnapshot;
    private String planIdSnapshot;
    private String billingEmail;
    private String customerDocumentNumber;
    private long developmentTotalCop;
    private long developmentFirstCop;
    private long developmentSecondCop;
    private long monthlyAmountCop;
    private SubscriptionStatus subscriptionStatus;
    private LocalDate subscriptionStartDate;
    private Integer billingDayOfMonth;
    private LocalDate nextDueDate;
    private String notes;
    private final Instant createdAt;
    private final String createdBy;
    private Instant updatedAt;
    private String updatedBy;

    public static BillingProfile create(String tenantId, CommercialTerms terms, String actor, Instant now) {
        Objects.requireNonNull(terms, "terms must not be null");
        return BillingProfile.builder()
                .id(UUID.randomUUID())
                .tenantId(tenantId)
                .tenantNameSnapshot(terms.getTenantNameSnapshot())
                .planIdSnapshot(terms.getPlanIdSnapshot())
                .billingEmail(terms.getBillingEmail())
                .customerDocumentNumber(normalizeOptional(terms.getCustomerDocumentNumber()))
                .developmentTotalCop(terms.getDevelopmentTotalCop())
                .developmentFirstCop(terms.getDevelopmentFirstCop())
                .developmentSecondCop(terms.getDevelopmentSecondCop())
                .monthlyAmountCop(terms.getMonthlyAmountCop())
                .subscriptionStatus(SubscriptionStatus.INACTIVE)
                .notes(terms.getNotes())
                .createdAt(now)
                .createdBy(actor)
                .updatedAt(now)
                .updatedBy(actor)
                .build();
    }

    public void updateCommercialTerms(
            CommercialTerms terms,
            boolean firstDevelopmentIssued,
            String actor,
            Instant now) {
        Objects.requireNonNull(terms, "terms must not be null");
        validateAmounts(
                terms.getDevelopmentTotalCop(),
                terms.getDevelopmentFirstCop(),
                terms.getDevelopmentSecondCop(),
                terms.getMonthlyAmountCop());
        if (firstDevelopmentIssued && terms.getDevelopmentFirstCop() != this.developmentFirstCop) {
            throw new BillingException(
                    BillingErrorCode.BILLING_DEVELOPMENT_FIRST_LOCKED,
                    "Cannot modify developmentFirstCop once the first development charge has been issued");
        }
        applyCommercialTerms(terms, actor, now);
    }

    public void activateSubscription(SubscriptionActivation activation, String actor, Instant now) {
        if (this.subscriptionStatus == SubscriptionStatus.ACTIVE) {
            throw new BillingException(
                    BillingErrorCode.BILLING_SUBSCRIPTION_ALREADY_ACTIVE,
                    "Monthly subscription is already active for tenant: " + tenantId);
        }
        Objects.requireNonNull(activation, "activation must not be null");
        LocalDate firstBillingDate = Objects.requireNonNull(
                activation.getFirstBillingDate(), "firstBillingDate must not be null");

        long effectiveMonthly = resolvePositiveMonthlyAmount(activation.getMonthlyAmountCop());
        int effectiveDay = resolveBillingDay(activation.getBillingDayOfMonth(), firstBillingDate);

        this.monthlyAmountCop = effectiveMonthly;
        this.subscriptionStatus = SubscriptionStatus.ACTIVE;
        this.subscriptionStartDate = firstBillingDate;
        this.billingDayOfMonth = effectiveDay;
        this.nextDueDate = firstBillingDate;
        this.updatedBy = requireNonBlank(actor, "actor");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void deactivateSubscription(String actor, Instant now) {
        this.subscriptionStatus = SubscriptionStatus.PAUSED;
        this.updatedBy = requireNonBlank(actor, "actor");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    public void advanceNextDueDate(LocalDate newNextDueDate, Instant now) {
        this.nextDueDate = Objects.requireNonNull(newNextDueDate, "newNextDueDate must not be null");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    private void applyCommercialTerms(CommercialTerms terms, String actor, Instant now) {
        this.tenantNameSnapshot = requireNonBlank(terms.getTenantNameSnapshot(), "tenantNameSnapshot");
        this.planIdSnapshot = requireNonBlank(terms.getPlanIdSnapshot(), "planIdSnapshot");
        this.billingEmail = requireNonBlank(terms.getBillingEmail(), "billingEmail");
        this.customerDocumentNumber = normalizeOptional(terms.getCustomerDocumentNumber());
        this.developmentTotalCop = terms.getDevelopmentTotalCop();
        this.developmentFirstCop = terms.getDevelopmentFirstCop();
        this.developmentSecondCop = terms.getDevelopmentSecondCop();
        this.monthlyAmountCop = terms.getMonthlyAmountCop();
        this.notes = terms.getNotes();
        this.updatedBy = requireNonBlank(actor, "actor");
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    private long resolvePositiveMonthlyAmount(Long overrideAmount) {
        long effective = overrideAmount != null ? overrideAmount : this.monthlyAmountCop;
        if (effective <= 0) {
            throw new BillingException(BillingErrorCode.BILLING_SETTINGS_INVALID, "monthlyAmountCop must be positive");
        }
        return effective;
    }

    private static int resolveBillingDay(Integer overrideDay, LocalDate firstBillingDate) {
        int day = overrideDay != null ? overrideDay : firstBillingDate.getDayOfMonth();
        if (day < 1 || day > 31) {
            throw new BillingException(
                    BillingErrorCode.BILLING_SETTINGS_INVALID,
                    "billingDayOfMonth must be between 1 and 31");
        }
        return day;
    }

    private void validate() {
        Objects.requireNonNull(id, "id must not be null");
        requireNonBlank(tenantId, "tenantId");
        this.tenantNameSnapshot = requireNonBlank(tenantNameSnapshot, "tenantNameSnapshot");
        this.planIdSnapshot = requireNonBlank(planIdSnapshot, "planIdSnapshot");
        this.billingEmail = requireNonBlank(billingEmail, "billingEmail");
        this.customerDocumentNumber = normalizeOptional(customerDocumentNumber);
        validateAmounts(developmentTotalCop, developmentFirstCop, developmentSecondCop, monthlyAmountCop);
        Objects.requireNonNull(subscriptionStatus, "subscriptionStatus must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        requireNonBlank(createdBy, "createdBy");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
        this.updatedBy = requireNonBlank(updatedBy, "updatedBy");
    }

    private static void validateAmounts(
            long developmentTotalCop,
            long developmentFirstCop,
            long developmentSecondCop,
            long monthlyAmountCop) {
        if (developmentTotalCop <= 0 || developmentFirstCop <= 0 || developmentSecondCop <= 0) {
            throw new BillingException(
                    BillingErrorCode.BILLING_DEVELOPMENT_SPLIT_INVALID,
                    "Development amounts must be positive integers in COP");
        }
        if (developmentFirstCop + developmentSecondCop != developmentTotalCop) {
            throw new BillingException(
                    BillingErrorCode.BILLING_DEVELOPMENT_SPLIT_INVALID,
                    "developmentFirstCop + developmentSecondCop must equal developmentTotalCop");
        }
        if (monthlyAmountCop <= 0) {
            throw new BillingException(
                    BillingErrorCode.BILLING_SETTINGS_INVALID,
                    "monthlyAmountCop must be a positive integer in COP");
        }
    }

    private static String normalizeOptional(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public static class BillingProfileBuilder {
        public BillingProfile build() {
            BillingProfile profile = internalBuild();
            profile.validate();
            return profile;
        }
    }
}
