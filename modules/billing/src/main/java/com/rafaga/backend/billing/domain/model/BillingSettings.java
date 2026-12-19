package com.rafaga.backend.billing.domain.model;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.vo.BillingSettingsUpdate;
import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import com.rafaga.backend.common.application.PlanCode;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

@Getter
@Builder(buildMethodName = "internalBuild")
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingSettings {

    public static final short SINGLETON_ID = 1;

    private static final int MAX_EMAIL_LENGTH = 254;
    private static final PaymentProvider DEFAULT_PAYMENT_PROVIDER = PaymentProvider.WOMPI;
    private static final int DEFAULT_DEV_FIRST_PERCENT = 25;
    private static final int DEFAULT_DEV_SECOND_PERCENT = 75;
    private static final int DEFAULT_DEV_FIRST_DUE_DAYS = 2;
    private static final int DEFAULT_DEV_SECOND_DUE_DAYS = 3;
    private static final int DEFAULT_MONTHLY_REMINDER_DAYS_BEFORE = 3;
    private static final boolean DEFAULT_MONTHLY_SEND_DUE_DAY_REMINDER = true;
    private static final int DEFAULT_MONTHLY_GRACE_DAYS = 1;
    private static final List<String> DEFAULT_INTERNAL_ALERT_EMAILS =
            List.of("edwin@rafaga.app", "sergio@rafaga.app");
    private static final String DEFAULT_SENDER_EMAIL = "facturacion@rafaga.app";
    private static final String DEFAULT_TIMEZONE = "America/Bogota";
    private static final Map<String, PlanDefaultPricing> DEFAULT_PLAN_PRICING = Map.of(
            PlanCode.STARTER.id(), new PlanDefaultPricing(499_000L, 119_900L),
            PlanCode.PRO.id(), new PlanDefaultPricing(799_000L, 219_900L),
            PlanCode.ENTERPRISE.id(), new PlanDefaultPricing(1_490_000L, 449_900L));

    private short id;
    private PaymentProvider defaultPaymentProvider;
    private int defaultDevFirstPercent;
    private int defaultDevSecondPercent;
    private int defaultDevFirstDueDays;
    private int defaultDevSecondDueDays;
    private int monthlyReminderDaysBefore;
    private boolean monthlySendDueDayReminder;
    private int monthlyGraceDays;
    private List<String> internalAlertEmails;
    private String senderEmail;
    private String timezone;
    private Map<String, PlanDefaultPricing> planDefaults;
    private Instant updatedAt;
    private String updatedBy;

    public static BillingSettings defaults(Instant now) {
        return BillingSettings.builder()
                .id(SINGLETON_ID)
                .defaultPaymentProvider(DEFAULT_PAYMENT_PROVIDER)
                .defaultDevFirstPercent(DEFAULT_DEV_FIRST_PERCENT)
                .defaultDevSecondPercent(DEFAULT_DEV_SECOND_PERCENT)
                .defaultDevFirstDueDays(DEFAULT_DEV_FIRST_DUE_DAYS)
                .defaultDevSecondDueDays(DEFAULT_DEV_SECOND_DUE_DAYS)
                .monthlyReminderDaysBefore(DEFAULT_MONTHLY_REMINDER_DAYS_BEFORE)
                .monthlySendDueDayReminder(DEFAULT_MONTHLY_SEND_DUE_DAY_REMINDER)
                .monthlyGraceDays(DEFAULT_MONTHLY_GRACE_DAYS)
                .internalAlertEmails(DEFAULT_INTERNAL_ALERT_EMAILS)
                .senderEmail(DEFAULT_SENDER_EMAIL)
                .timezone(DEFAULT_TIMEZONE)
                .planDefaults(DEFAULT_PLAN_PRICING)
                .updatedAt(now)
                .build();
    }

    public void update(BillingSettingsUpdate update, String actor, Instant now) {
        if (update == null) {
            throw invalid("Settings update payload must not be null");
        }
        applyAndValidate(update);
        this.updatedBy = actor;
        this.updatedAt = now;
    }

    private void validate() {
        if (this.id == 0) {
            this.id = SINGLETON_ID;
        }
        applyAndValidate(toUpdateSnapshot());
    }

    private BillingSettingsUpdate toUpdateSnapshot() {
        return BillingSettingsUpdate.builder()
                .defaultPaymentProvider(defaultPaymentProvider)
                .defaultDevFirstPercent(defaultDevFirstPercent)
                .defaultDevSecondPercent(defaultDevSecondPercent)
                .defaultDevFirstDueDays(defaultDevFirstDueDays)
                .defaultDevSecondDueDays(defaultDevSecondDueDays)
                .monthlyReminderDaysBefore(monthlyReminderDaysBefore)
                .monthlySendDueDayReminder(monthlySendDueDayReminder)
                .monthlyGraceDays(monthlyGraceDays)
                .internalAlertEmails(internalAlertEmails)
                .senderEmail(senderEmail)
                .timezone(timezone)
                .planDefaults(planDefaults)
                .build();
    }

    private void applyAndValidate(BillingSettingsUpdate cfg) {
        validateProviderAndPercentages(cfg);
        validateScheduleDurations(cfg);
        List<String> normalizedAlerts = validateAlertEmails(cfg.getInternalAlertEmails());
        String normalizedSender = validateSingleEmail(cfg.getSenderEmail(), "senderEmail");
        String normalizedTimezone = validateTimezone(cfg.getTimezone());
        Map<String, PlanDefaultPricing> copiedPlans = validatePlans(cfg.getPlanDefaults());

        this.defaultPaymentProvider = cfg.getDefaultPaymentProvider();
        this.defaultDevFirstPercent = cfg.getDefaultDevFirstPercent();
        this.defaultDevSecondPercent = cfg.getDefaultDevSecondPercent();
        this.defaultDevFirstDueDays = cfg.getDefaultDevFirstDueDays();
        this.defaultDevSecondDueDays = cfg.getDefaultDevSecondDueDays();
        this.monthlyReminderDaysBefore = cfg.getMonthlyReminderDaysBefore();
        this.monthlySendDueDayReminder = cfg.isMonthlySendDueDayReminder();
        this.monthlyGraceDays = cfg.getMonthlyGraceDays();
        this.internalAlertEmails = normalizedAlerts;
        this.senderEmail = normalizedSender;
        this.timezone = normalizedTimezone;
        this.planDefaults = copiedPlans;
    }

    private static void validateProviderAndPercentages(BillingSettingsUpdate cfg) {
        if (cfg.getDefaultPaymentProvider() == null) {
            throw invalid("defaultPaymentProvider must not be null");
        }
        if (cfg.getDefaultDevFirstPercent() <= 0
                || cfg.getDefaultDevSecondPercent() <= 0
                || cfg.getDefaultDevFirstPercent() + cfg.getDefaultDevSecondPercent() != 100) {
            throw invalid("Development percentages must be positive and sum to 100");
        }
    }

    private static void validateScheduleDurations(BillingSettingsUpdate cfg) {
        if (cfg.getDefaultDevFirstDueDays() < 1 || cfg.getDefaultDevSecondDueDays() < 1) {
            throw invalid("Development due days must be at least 1");
        }
        if (cfg.getMonthlyReminderDaysBefore() < 1 || cfg.getMonthlyGraceDays() < 1) {
            throw invalid("Monthly reminder and grace days must be at least 1");
        }
    }

    private static List<String> validateAlertEmails(List<String> alertEmails) {
        if (alertEmails == null || alertEmails.isEmpty()) {
            throw invalid("internalAlertEmails must contain at least one valid email");
        }
        return alertEmails.stream()
                .map(email -> validateSingleEmail(email, "internalAlertEmails"))
                .toList();
    }

    private static String validateSingleEmail(String email, String field) {
        if (email == null || !isValidEmail(email.trim())) {
            throw invalid("Invalid email in " + field + ": " + email);
        }
        return email.trim();
    }

    private static boolean isValidEmail(String email) {
        if (email.isEmpty() || email.length() > MAX_EMAIL_LENGTH) {
            return false;
        }
        for (int i = 0; i < email.length(); i++) {
            if (Character.isWhitespace(email.charAt(i))) {
                return false;
            }
        }
        int at = email.indexOf('@');
        if (at <= 0 || at != email.lastIndexOf('@')) {
            return false;
        }
        int dot = email.indexOf('.', at + 2);
        return dot > at + 1 && dot < email.length() - 1 && !email.endsWith(".");
    }

    private static String validateTimezone(String tz) {
        if (tz == null || tz.isBlank()) {
            throw invalid("timezone must not be blank");
        }
        try {
            ZoneId.of(tz.trim());
            return tz.trim();
        } catch (DateTimeException ex) {
            throw invalid("Invalid timezone: " + tz);
        }
    }

    private static Map<String, PlanDefaultPricing> validatePlans(Map<String, PlanDefaultPricing> plans) {
        if (plans == null || plans.isEmpty()) {
            throw invalid("planDefaults must not be empty");
        }
        Map<String, PlanDefaultPricing> copied = new LinkedHashMap<>();
        for (Map.Entry<String, PlanDefaultPricing> entry : plans.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                throw invalid("planDefaults contains invalid plan entry");
            }
            copied.put(entry.getKey().trim(), entry.getValue());
        }
        return Map.copyOf(copied);
    }

    private static BillingException invalid(String message) {
        return new BillingException(BillingErrorCode.BILLING_SETTINGS_INVALID, message);
    }

    public static class BillingSettingsBuilder {
        public BillingSettings build() {
            BillingSettings settings = internalBuild();
            settings.validate();
            return settings;
        }
    }
}
