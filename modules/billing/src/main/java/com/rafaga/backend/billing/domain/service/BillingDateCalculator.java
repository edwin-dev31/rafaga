package com.rafaga.backend.billing.domain.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Pure domain date calculator using an injectable {@link Clock} and configurable
 * operational timezone (default {@code America/Bogota}).
 */
@Component
public class BillingDateCalculator {

    private final Clock clock;

    @Autowired
    public BillingDateCalculator() {
        this(Clock.systemUTC());
    }

    public BillingDateCalculator(Clock clock) {
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public Instant now() {
        return clock.instant();
    }

    public LocalDate today(String timezone) {
        return LocalDate.ofInstant(clock.instant(), ZoneId.of(timezone));
    }

    /**
     * Advances to the next month while clamping {@code billingDayOfMonth} to the
     * last valid day of shorter months (e.g. Feb 28/29, Apr 30).
     */
    public LocalDate nextMonthlyDueDate(LocalDate currentDueDate, int billingDayOfMonth) {
        Objects.requireNonNull(currentDueDate, "currentDueDate must not be null");
        if (billingDayOfMonth < 1 || billingDayOfMonth > 31) {
            throw new IllegalArgumentException("billingDayOfMonth must be between 1 and 31");
        }
        YearMonth nextMonth = YearMonth.from(currentDueDate).plusMonths(1);
        return nextMonth.atDay(Math.min(billingDayOfMonth, nextMonth.lengthOfMonth()));
    }

    public LocalDate monthlyIssueDate(LocalDate dueDate, int reminderDaysBefore) {
        return Objects.requireNonNull(dueDate, "dueDate must not be null").minusDays(reminderDaysBefore);
    }

    public LocalDate monthlyOverdueAlertDate(LocalDate dueDate, int graceDays) {
        return Objects.requireNonNull(dueDate, "dueDate must not be null").plusDays(graceDays);
    }

    public LocalDate developmentDueDate(LocalDate issueDate, int dueDays) {
        return Objects.requireNonNull(issueDate, "issueDate must not be null").plusDays(dueDays);
    }

    public String billingPeriod(LocalDate dueDate) {
        return YearMonth.from(Objects.requireNonNull(dueDate, "dueDate must not be null")).toString();
    }
}
