package com.rafaga.backend.billing.application.command;

import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UpdateBillingSettingsCommand {
    private final PaymentProvider defaultPaymentProvider;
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
}
