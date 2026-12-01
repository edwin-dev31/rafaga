package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.BillingNotification;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingNotificationDto {
    private final UUID id;
    private final String notificationType;
    private final List<String> recipients;
    private final String status;
    private final int attempts;
    private final Instant sentAt;
    private final String lastError;

    public static BillingNotificationDto from(BillingNotification notification) {
        return BillingNotificationDto.builder()
                .id(notification.getId())
                .notificationType(notification.getNotificationType().name())
                .recipients(notification.getRecipients())
                .status(notification.getStatus().name())
                .attempts(notification.getAttempts())
                .sentAt(notification.getSentAt())
                .lastError(notification.getLastError())
                .build();
    }
}
