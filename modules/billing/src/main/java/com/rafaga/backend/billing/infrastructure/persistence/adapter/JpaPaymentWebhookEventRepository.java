package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import com.rafaga.backend.billing.application.port.out.repository.PaymentWebhookEventRepository;
import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.billing.infrastructure.persistence.entity.PaymentWebhookEventEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.PaymentWebhookEventJpaRepository;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JpaPaymentWebhookEventRepository implements PaymentWebhookEventRepository {

    private final PaymentWebhookEventJpaRepository jpaRepository;

    @Override
    public Optional<PaymentWebhookEvent> findByProviderAndEventKey(
            PaymentProvider provider,
            String providerEventKey) {
        return jpaRepository.findByPaymentProviderAndProviderEventKey(provider.name(), providerEventKey)
                .map(this::toDomain);
    }

    @Override
    public List<PaymentWebhookEvent> findByChargeId(UUID chargeId) {
        return jpaRepository.findByChargeIdOrderByReceivedAtDesc(chargeId).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public PaymentWebhookEvent save(PaymentWebhookEvent event) {
        return toDomain(jpaRepository.save(toEntity(event)));
    }

    private PaymentWebhookEvent toDomain(PaymentWebhookEventEntity entity) {
        return PaymentWebhookEvent.builder()
                .id(entity.getId())
                .paymentProvider(PaymentProvider.valueOf(entity.getPaymentProvider()))
                .providerEventKey(entity.getProviderEventKey())
                .eventType(entity.getEventType())
                .providerTransactionId(entity.getProviderTransactionId())
                .providerPaymentLinkId(entity.getProviderPaymentLinkId())
                .transactionStatus(entity.getTransactionStatus())
                .amountInMinorUnits(entity.getAmountInMinorUnits())
                .currency(entity.getCurrency())
                .chargeId(entity.getChargeId())
                .processingResult(WebhookProcessingResult.valueOf(entity.getProcessingResult()))
                .discrepancyReason(entity.getDiscrepancyReason())
                .rawPayload(entity.getRawPayloadJson())
                .receivedAt(entity.getReceivedAt())
                .processedAt(entity.getProcessedAt())
                .build();
    }

    private PaymentWebhookEventEntity toEntity(PaymentWebhookEvent event) {
        return PaymentWebhookEventEntity.builder()
                .id(event.getId())
                .paymentProvider(event.getPaymentProvider().name())
                .providerEventKey(event.getProviderEventKey())
                .eventType(event.getEventType())
                .providerTransactionId(event.getProviderTransactionId())
                .providerPaymentLinkId(event.getProviderPaymentLinkId())
                .transactionStatus(event.getTransactionStatus())
                .amountInMinorUnits(event.getAmountInMinorUnits())
                .currency(event.getCurrency())
                .chargeId(event.getChargeId())
                .processingResult(event.getProcessingResult().name())
                .discrepancyReason(event.getDiscrepancyReason())
                .rawPayloadJson(event.getRawPayload())
                .receivedAt(event.getReceivedAt())
                .processedAt(event.getProcessedAt())
                .build();
    }
}
