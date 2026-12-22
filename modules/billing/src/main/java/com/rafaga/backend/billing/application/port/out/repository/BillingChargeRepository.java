package com.rafaga.backend.billing.application.port.out.repository;

import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingChargeRepository {

    Optional<BillingCharge> findById(UUID chargeId);

    Optional<BillingCharge> findByProviderPaymentLinkId(PaymentProvider provider, String paymentLinkId);

    Optional<BillingCharge> findByReference(String reference);

    boolean existsActiveOrPaidDevelopmentCharge(String tenantId, ChargeType chargeType);

    boolean existsActiveOrPaidMonthlyCharge(String tenantId, String billingPeriod);

    List<BillingCharge> findByTenantId(String tenantId);

    List<BillingCharge> findByFilters(String tenantId, ChargeType chargeType, ChargeStatus status);

    List<BillingCharge> findPendingDueOn(LocalDate dueDate);

    List<BillingCharge> findPendingDueOnOrBefore(LocalDate cutoffDueDate);

    List<BillingCharge> findPaid(String tenantId, Instant from, Instant to);

    List<BillingCharge> findPayableByProvider(PaymentProvider provider);

    List<BillingCharge> findPayableByTenantIds(List<String> tenantIds);

    BillingCharge save(BillingCharge charge);
}
