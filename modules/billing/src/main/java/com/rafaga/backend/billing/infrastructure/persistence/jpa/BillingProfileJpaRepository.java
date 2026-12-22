package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingProfileEntity;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillingProfileJpaRepository extends JpaRepository<BillingProfileEntity, UUID> {

    Optional<BillingProfileEntity> findByTenantId(String tenantId);

    List<BillingProfileEntity> findByCustomerDocumentNumber(String customerDocumentNumber);

    List<BillingProfileEntity> findBySubscriptionStatusAndNextDueDateLessThanEqual(
            String subscriptionStatus,
            LocalDate maxNextDueDate);
}
