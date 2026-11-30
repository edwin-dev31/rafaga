package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingNotificationEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillingNotificationJpaRepository extends JpaRepository<BillingNotificationEntity, UUID> {

    Optional<BillingNotificationEntity> findByIdempotencyKey(String idempotencyKey);

    List<BillingNotificationEntity> findByChargeIdOrderByCreatedAtDesc(UUID chargeId);

    List<BillingNotificationEntity> findByStatusAndAttemptsLessThan(String status, short maxRetries);
}
