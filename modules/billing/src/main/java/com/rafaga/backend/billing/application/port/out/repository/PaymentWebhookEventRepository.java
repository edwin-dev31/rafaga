package com.rafaga.backend.billing.application.port.out.repository;

import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentWebhookEventRepository {

    Optional<PaymentWebhookEvent> findByProviderAndEventKey(PaymentProvider provider, String providerEventKey);

    List<PaymentWebhookEvent> findByChargeId(UUID chargeId);

    PaymentWebhookEvent save(PaymentWebhookEvent event);
}
