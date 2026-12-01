package com.rafaga.backend.billing.application.port.out.repository;

import com.rafaga.backend.billing.domain.model.BillingNotification;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface BillingNotificationRepository {

    Optional<BillingNotification> findByIdempotencyKey(String idempotencyKey);

    List<BillingNotification> findByChargeId(UUID chargeId);

    List<BillingNotification> findRetryableFailed(int maxRetries);

    BillingNotification save(BillingNotification notification);
}
