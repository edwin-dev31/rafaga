package com.rafaga.backend.billing.infrastructure.web.request;

import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;

public record UpdateBillingSettingsRequest(
        @NotBlank String defaultPaymentProvider,
        int defaultDevFirstPercent,
        int defaultDevSecondPercent,
        int defaultDevFirstDueDays,
        int defaultDevSecondDueDays,
        int monthlyReminderDaysBefore,
        boolean monthlySendDueDayReminder,
        int monthlyGraceDays,
        @NotEmpty List<String> internalAlertEmails,
        @NotBlank String senderEmail,
        @NotBlank String timezone,
        @NotNull Map<String, PlanDefaultPricing> planDefaults) {
}
