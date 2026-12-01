package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.PaymentWebhookEventEntity;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentWebhookEventJpaRepository extends JpaRepository<PaymentWebhookEventEntity, UUID> {

    Optional<PaymentWebhookEventEntity> findByPaymentProviderAndProviderEventKey(
            String paymentProvider,
            String providerEventKey);

    List<PaymentWebhookEventEntity> findByChargeIdOrderByReceivedAtDesc(UUID chargeId);
}
