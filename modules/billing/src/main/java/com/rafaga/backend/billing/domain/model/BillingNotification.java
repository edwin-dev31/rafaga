package com.rafaga.backend.billing.domain.model;

import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder(buildMethodName = "internalBuild")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingNotification {

    private final UUID id;
    private final UUID chargeId;
    private final String tenantId;
    private final NotificationType notificationType;
    private List<String> recipients;
    private final String subject;
    private NotificationStatus status;
    private final String idempotencyKey;
    private String providerMsgId;
    private int attempts;
    private String lastError;
    private Instant sentAt;
    private final Instant createdAt;
    private Instant updatedAt;

    public static BillingNotification pending(
            UUID chargeId,
            String tenantId,
            NotificationType type,
            List<String> recipients,
            String subject,
            String idempotencyKey,
            Instant now) {
        return BillingNotification.builder()
                .id(UUID.randomUUID())
                .chargeId(chargeId)
                .tenantId(tenantId)
                .notificationType(type)
                .recipients(recipients)
                .subject(subject)
                .status(NotificationStatus.PENDING)
                .idempotencyKey(idempotencyKey)
                .attempts(0)
                .createdAt(now)
                .updatedAt(now)
                .build();
    }

    public void markSent(String msgId, Instant now) {
        this.attempts++;
        this.status = NotificationStatus.SENT;
        this.providerMsgId = msgId;
        this.lastError = null;
        this.sentAt = Objects.requireNonNull(now, "now must not be null");
        this.updatedAt = now;
    }

    public void markFailed(String error, int maxRetries, Instant now) {
        this.attempts++;
        this.lastError = error;
        this.status = this.attempts >= maxRetries ? NotificationStatus.EXHAUSTED : NotificationStatus.FAILED;
        this.updatedAt = Objects.requireNonNull(now, "now must not be null");
    }

    private void validate() {
        Objects.requireNonNull(id, "id must not be null");
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        Objects.requireNonNull(notificationType, "notificationType must not be null");
        this.recipients = List.copyOf(Objects.requireNonNull(recipients, "recipients must not be null"));
        Objects.requireNonNull(subject, "subject must not be null");
        Objects.requireNonNull(status, "status must not be null");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey must not be null");
        Objects.requireNonNull(createdAt, "createdAt must not be null");
        Objects.requireNonNull(updatedAt, "updatedAt must not be null");
    }

    public static class BillingNotificationBuilder {
        public BillingNotification build() {
            BillingNotification notification = internalBuild();
            notification.validate();
            return notification;
        }
    }
}
