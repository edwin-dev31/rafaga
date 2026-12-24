package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingChargeEntity;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface BillingChargeJpaRepository
        extends JpaRepository<BillingChargeEntity, UUID>, JpaSpecificationExecutor<BillingChargeEntity> {

    Optional<BillingChargeEntity> findByPaymentProviderAndProviderPaymentLinkId(
            String paymentProvider,
            String providerPaymentLinkId);

    Optional<BillingChargeEntity> findByReference(String reference);

    boolean existsByTenantIdAndChargeTypeAndStatusNot(String tenantId, String chargeType, String excludedStatus);

    boolean existsByTenantIdAndChargeTypeAndBillingPeriodAndStatusNot(
            String tenantId,
            String chargeType,
            String billingPeriod,
            String excludedStatus);

    List<BillingChargeEntity> findByTenantIdOrderByCreatedAtDesc(String tenantId);

    List<BillingChargeEntity> findByStatusAndDueDate(String status, LocalDate dueDate);

    List<BillingChargeEntity> findByStatusAndDueDateLessThanEqual(String status, LocalDate cutoffDueDate);
}
