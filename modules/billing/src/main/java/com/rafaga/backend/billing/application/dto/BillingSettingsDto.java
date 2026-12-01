package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingSettingsDto {
    private final String defaultPaymentProvider;
    private final int defaultDevFirstPercent;
    private final int defaultDevSecondPercent;
    private final int defaultDevFirstDueDays;
    private final int defaultDevSecondDueDays;
    private final int monthlyReminderDaysBefore;
    private final boolean monthlySendDueDayReminder;
    private final int monthlyGraceDays;
    private final List<String> internalAlertEmails;
    private final String senderEmail;
    private final String timezone;
    private final Map<String, PlanDefaultPricing> planDefaults;
    private final Instant updatedAt;
    private final String updatedBy;

    public static BillingSettingsDto from(BillingSettings settings) {
        return BillingSettingsDto.builder()
                .defaultPaymentProvider(settings.getDefaultPaymentProvider().name())
                .defaultDevFirstPercent(settings.getDefaultDevFirstPercent())
                .defaultDevSecondPercent(settings.getDefaultDevSecondPercent())
                .defaultDevFirstDueDays(settings.getDefaultDevFirstDueDays())
                .defaultDevSecondDueDays(settings.getDefaultDevSecondDueDays())
                .monthlyReminderDaysBefore(settings.getMonthlyReminderDaysBefore())
                .monthlySendDueDayReminder(settings.isMonthlySendDueDayReminder())
                .monthlyGraceDays(settings.getMonthlyGraceDays())
                .internalAlertEmails(settings.getInternalAlertEmails())
                .senderEmail(settings.getSenderEmail())
                .timezone(settings.getTimezone())
                .planDefaults(settings.getPlanDefaults())
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .build();
    }
}
