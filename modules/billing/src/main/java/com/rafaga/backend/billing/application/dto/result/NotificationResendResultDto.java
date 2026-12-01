package com.rafaga.backend.billing.application.dto.result;

import java.time.Instant;
import java.util.UUID;

public record NotificationResendResultDto(
        UUID notificationId,
        String status,
        Instant sentAt) {
}
