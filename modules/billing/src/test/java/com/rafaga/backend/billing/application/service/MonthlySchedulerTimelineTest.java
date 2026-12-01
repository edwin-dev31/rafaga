package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.billing.application.command.ActivateSubscriptionCommand;
import com.rafaga.backend.billing.application.command.ChargeFilterCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.result.SchedulerRunResultDto;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Task 9.2: Monthly timeline in America/Bogota (day 12 -> 15 -> 16 internal-only alert),
 * short-month clamping (days 29/30/31), missed-day recovery, and scheduler idempotency.
 */
class MonthlySchedulerTimelineTest {

    private InMemoryBillingTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = new InMemoryBillingTestHarness();
        harness.registerTenant("tienda-demo", "Tienda Demo", "starter");
        harness.setBogotaDate(2026, 5, 1);

        harness.profileService.upsertProfile("tienda-demo", UpsertBillingProfileCommand.builder()
                .billingEmail("cliente@tiendademo.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(124_750L)
                .developmentSecondCop(374_250L)
                .monthlyAmountCop(119_900L)
                .build(), "admin@rafaga.app");
    }

    @Test
    void executesFullBogotaTimelineDay12To15To16WithInternalOnlyOverdueAlert() {
        harness.subscriptionBillingService.activate(
                "tienda-demo",
                new ActivateSubscriptionCommand(119_900L, LocalDate.of(2026, 5, 15), 15),
                "admin@rafaga.app");

        // Day 11: too early -> nothing emitted
        harness.setBogotaDate(2026, 5, 11);
        SchedulerRunResultDto day11 = harness.schedulerService.runDailyCycle();
        assertThat(day11.monthlyChargesIssued()).isZero();
        assertThat(harness.sentEmails).isEmpty();

        // Day 12: emit charge + email client (running twice is idempotent)
        harness.setBogotaDate(2026, 5, 12);
        SchedulerRunResultDto day12First = harness.schedulerService.runDailyCycle();
        SchedulerRunResultDto day12Second = harness.schedulerService.runDailyCycle();
        assertThat(day12First.monthlyChargesIssued()).isEqualTo(1);
        assertThat(day12Second.monthlyChargesIssued()).isZero();
        assertThat(harness.sentEmails).hasSize(1);
        assertThat(harness.sentEmails.getFirst().getRecipients()).containsExactly("cliente@tiendademo.co");

        // Day 15: due-day reminder to client (idempotent on second run)
        harness.setBogotaDate(2026, 5, 15);
        harness.schedulerService.runDailyCycle();
        harness.schedulerService.runDailyCycle();
        assertThat(harness.sentEmails).hasSize(2);
        assertThat(harness.sentEmails.get(1).getRecipients()).containsExactly("cliente@tiendademo.co");

        // Day 16 (grace day): transition to OVERDUE + email ONLY internalAlertEmails (ZERO to client)
        harness.setBogotaDate(2026, 5, 16);
        SchedulerRunResultDto day16 = harness.schedulerService.runDailyCycle();
        assertThat(day16.chargesMarkedOverdue()).isEqualTo(1);

        List<BillingChargeDto> overdue = harness.chargeManagementService.listCharges(
                new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, ChargeStatus.OVERDUE));
        assertThat(overdue).hasSize(1);

        assertThat(harness.sentEmails).hasSize(3);
        assertThat(harness.sentEmails.get(2).getRecipients())
                .containsExactly("edwin@rafaga.app", "sergio@rafaga.app");
        assertThat(harness.sentEmails.get(2).getRecipients()).doesNotContain("cliente@tiendademo.co");
    }

    @Test
    void clampsBillingDay31AcrossFebruaryAndAprilAndRecoversMissedDays() {
        harness.setBogotaDate(2026, 1, 15);
        harness.subscriptionBillingService.activate(
                "tienda-demo",
                new ActivateSubscriptionCommand(119_900L, LocalDate.of(2026, 1, 31), 31),
                "admin@rafaga.app");

        // Missed Jan 28..29 -> running on Jan 30 still emits Jan 31 charge and advances to Feb 28
        harness.setBogotaDate(2026, 1, 30);
        harness.schedulerService.runDailyCycle();
        assertThat(harness.profileService.getProfileDetail("tienda-demo").getNextDueDate())
                .isEqualTo(LocalDate.of(2026, 2, 28));

        // Feb 25 (28 - 3) emits Feb 28 charge and advances to Mar 31
        harness.setBogotaDate(2026, 2, 25);
        harness.schedulerService.runDailyCycle();
        assertThat(harness.profileService.getProfileDetail("tienda-demo").getNextDueDate())
                .isEqualTo(LocalDate.of(2026, 3, 31));

        // Mar 28 emits Mar 31 charge and advances to Apr 30
        harness.setBogotaDate(2026, 3, 28);
        harness.schedulerService.runDailyCycle();
        assertThat(harness.profileService.getProfileDetail("tienda-demo").getNextDueDate())
                .isEqualTo(LocalDate.of(2026, 4, 30));
    }
}
