package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import com.rafaga.backend.billing.application.port.out.repository.BillingNotificationRepository;
import com.rafaga.backend.billing.domain.model.BillingNotification;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingNotificationEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingNotificationJpaRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class JpaBillingNotificationRepository implements BillingNotificationRepository {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };

    private final BillingNotificationJpaRepository jpaRepository;
    private final ObjectMapper objectMapper;

    @Override
    public Optional<BillingNotification> findByIdempotencyKey(String idempotencyKey) {
        return jpaRepository.findByIdempotencyKey(idempotencyKey).map(this::toDomain);
    }

    @Override
    public List<BillingNotification> findByChargeId(UUID chargeId) {
        return jpaRepository.findByChargeIdOrderByCreatedAtDesc(chargeId).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingNotification> findRetryableFailed(int maxRetries) {
        return jpaRepository.findByStatusAndAttemptsLessThan(NotificationStatus.FAILED.name(), (short) maxRetries)
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public BillingNotification save(BillingNotification notification) {
        return toDomain(jpaRepository.save(toEntity(notification)));
    }

    private BillingNotification toDomain(BillingNotificationEntity entity) {
        return BillingNotification.builder()
                .id(entity.getId())
                .chargeId(entity.getChargeId())
                .tenantId(entity.getTenantId())
                .notificationType(NotificationType.valueOf(entity.getNotificationType()))
                .recipients(objectMapper.readValue(entity.getRecipientsJson(), STRING_LIST))
                .subject(entity.getSubject())
                .status(NotificationStatus.valueOf(entity.getStatus()))
                .idempotencyKey(entity.getIdempotencyKey())
                .providerMsgId(entity.getProviderMsgId())
                .attempts(entity.getAttempts())
                .lastError(entity.getLastError())
                .sentAt(entity.getSentAt())
                .createdAt(entity.getCreatedAt())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private BillingNotificationEntity toEntity(BillingNotification notification) {
        return BillingNotificationEntity.builder()
                .id(notification.getId())
                .chargeId(notification.getChargeId())
                .tenantId(notification.getTenantId())
                .notificationType(notification.getNotificationType().name())
                .recipientsJson(objectMapper.writeValueAsString(notification.getRecipients()))
                .subject(notification.getSubject())
                .status(notification.getStatus().name())
                .idempotencyKey(notification.getIdempotencyKey())
                .providerMsgId(notification.getProviderMsgId())
                .attempts((short) notification.getAttempts())
                .lastError(notification.getLastError())
                .sentAt(notification.getSentAt())
                .createdAt(notification.getCreatedAt())
                .updatedAt(notification.getUpdatedAt())
                .build();
    }
}
