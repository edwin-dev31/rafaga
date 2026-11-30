package com.rafaga.backend.billing.domain.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BillingDateCalculatorTest {

    @Test
    void resolvesTodayInBogotaTimezoneAcrossUtcMidnight() {
        // 2026-05-13T02:30:00Z is still 2026-05-12 21:30 in America/Bogota (UTC-5)
        Clock fixedClock = Clock.fixed(Instant.parse("2026-05-13T02:30:00Z"), ZoneOffset.UTC);
        BillingDateCalculator calculator = new BillingDateCalculator(fixedClock);

        assertThat(calculator.today("America/Bogota")).isEqualTo(LocalDate.of(2026, 5, 12));
    }

    @Test
    void clampsShortMonthsForBillingDays29To31() {
        BillingDateCalculator calculator = new BillingDateCalculator();

        // Day 31 in non-leap February 2026 -> Feb 28, then March 31, then April 30
        LocalDate jan31 = LocalDate.of(2026, 1, 31);
        LocalDate feb2026 = calculator.nextMonthlyDueDate(jan31, 31);
        LocalDate mar2026 = calculator.nextMonthlyDueDate(feb2026, 31);
        LocalDate apr2026 = calculator.nextMonthlyDueDate(mar2026, 31);

        assertThat(feb2026).isEqualTo(LocalDate.of(2026, 2, 28));
        assertThat(mar2026).isEqualTo(LocalDate.of(2026, 3, 31));
        assertThat(apr2026).isEqualTo(LocalDate.of(2026, 4, 30));

        // Leap year February 2028 -> Feb 29
        LocalDate feb2028 = calculator.nextMonthlyDueDate(LocalDate.of(2028, 1, 31), 31);
        assertThat(feb2028).isEqualTo(LocalDate.of(2028, 2, 29));
    }

    @Test
    void computesIssueDateGraceAlertDateAndBillingPeriod() {
        BillingDateCalculator calculator = new BillingDateCalculator();
        LocalDate dueDate = LocalDate.of(2026, 5, 15);

        assertThat(calculator.monthlyIssueDate(dueDate, 3)).isEqualTo(LocalDate.of(2026, 5, 12));
        assertThat(calculator.monthlyOverdueAlertDate(dueDate, 1)).isEqualTo(LocalDate.of(2026, 5, 16));
        assertThat(calculator.billingPeriod(dueDate)).isEqualTo("2026-05");
        assertThat(calculator.developmentDueDate(LocalDate.of(2026, 5, 10), 2))
                .isEqualTo(LocalDate.of(2026, 5, 12));
    }
}
