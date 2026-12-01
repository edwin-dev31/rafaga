package com.rafaga.backend.billing.application.dto.result;

import java.time.LocalDate;

public record SchedulerRunResultDto(
        LocalDate executionDate,
        int monthlyChargesIssued,
        int dueDayRemindersSent,
        int chargesMarkedOverdue,
        int failedNotificationsRetried) {
}
