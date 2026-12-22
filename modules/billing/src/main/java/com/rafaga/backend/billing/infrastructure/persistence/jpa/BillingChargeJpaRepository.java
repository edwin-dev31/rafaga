package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingChargeEntity;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BillingChargeJpaRepository extends JpaRepository<BillingChargeEntity, UUID> {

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

    @Query("""
            SELECT c FROM BillingChargeEntity c
            WHERE c.paymentProvider = :paymentProvider
              AND c.status IN ('PENDING', 'OVERDUE')
            ORDER BY c.createdAt ASC
            """)
    List<BillingChargeEntity> findPayableByProvider(@Param("paymentProvider") String paymentProvider);

    @Query("""
            SELECT c FROM BillingChargeEntity c
            WHERE c.tenantId IN :tenantIds
              AND c.status IN ('PENDING', 'OVERDUE')
            ORDER BY c.dueDate ASC, c.createdAt DESC
            """)
    List<BillingChargeEntity> findPayableByTenantIds(@Param("tenantIds") List<String> tenantIds);

    @Query("""
            SELECT c FROM BillingChargeEntity c
            WHERE (:tenantId IS NULL OR c.tenantId = :tenantId)
              AND (:chargeType IS NULL OR c.chargeType = :chargeType)
              AND (:status IS NULL OR c.status = :status)
            ORDER BY c.createdAt DESC
            """)
    List<BillingChargeEntity> findFiltered(
            @Param("tenantId") String tenantId,
            @Param("chargeType") String chargeType,
            @Param("status") String status);

    @Query("""
            SELECT c FROM BillingChargeEntity c
            WHERE c.status = 'PAID'
              AND (:tenantId IS NULL OR c.tenantId = :tenantId)
              AND (:from IS NULL OR c.paidAt >= :from)
              AND (:to IS NULL OR c.paidAt <= :to)
            ORDER BY c.paidAt DESC
            """)
    List<BillingChargeEntity> findPaidFiltered(
            @Param("tenantId") String tenantId,
            @Param("from") Instant from,
            @Param("to") Instant to);
}
