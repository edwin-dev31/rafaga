package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.billing.application.command.ActivateSubscriptionCommand;
import com.rafaga.backend.billing.application.command.ChargeFilterCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Task 9.1: Rigorous tests for the critical invariant that modifying monthlyAmountCop
 * before vs. after emitting a monthly payment link never mutates already-issued charges.
 */
class MonthlyAmountImmutabilityTest {

    private InMemoryBillingTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = new InMemoryBillingTestHarness();
        harness.registerTenant("tienda-demo", "Tienda Demo", "starter");
        harness.setBogotaDate(2026, 5, 1);

        harness.profileService.upsertProfile("tienda-demo", profileCommand(119_900L), "admin@rafaga.app");
        harness.subscriptionBillingService.activate(
                "tienda-demo",
                new ActivateSubscriptionCommand(119_900L, LocalDate.of(2026, 5, 15), 15),
                "admin@rafaga.app");
    }

    @Test
    void editingMonthlyAmountBeforeEmissionAppliesToCurrentMonth() {
        // Day 11 (before day 12 emission): update monthly amount 119.900 -> 149.900
        harness.setBogotaDate(2026, 5, 11);
        harness.profileService.upsertProfile("tienda-demo", profileCommand(149_900L), "admin@rafaga.app");

        // Day 12: scheduler emits May charge using the updated 149.900 amount
        harness.setBogotaDate(2026, 5, 12);
        harness.schedulerService.runDailyCycle();

        List<BillingChargeDto> charges = harness.chargeManagementService.listCharges(
                new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, null));
        assertThat(charges).hasSize(1);
        assertThat(charges.getFirst().getBillingPeriod()).isEqualTo("2026-05");
        assertThat(charges.getFirst().getAmountCop()).isEqualTo(149_900L);
    }

    @Test
    void editingMonthlyAmountAfterEmissionKeepsIssuedChargeIntactAndAppliesToNextMonth() {
        // Day 12: scheduler emits May charge for 119.900
        harness.setBogotaDate(2026, 5, 12);
        harness.schedulerService.runDailyCycle();

        BillingChargeDto mayBeforeEdit = harness.chargeManagementService
                .listCharges(new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, null))
                .getFirst();
        assertThat(mayBeforeEdit.getAmountCop()).isEqualTo(119_900L);

        // Day 13 & Day 14: multiple edits after emission -> 149.900, then 169.900
        harness.setBogotaDate(2026, 5, 13);
        harness.profileService.upsertProfile("tienda-demo", profileCommand(149_900L), "admin@rafaga.app");
        harness.setBogotaDate(2026, 5, 14);
        harness.profileService.upsertProfile("tienda-demo", profileCommand(169_900L), "admin@rafaga.app");

        // May charge must remain 100% untouched (amount, reference, dueDate, linkId)
        BillingChargeDto mayAfterEdit = harness.chargeManagementService
                .listCharges(new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, null))
                .getFirst();
        assertThat(mayAfterEdit.getAmountCop()).isEqualTo(119_900L);
        assertThat(mayAfterEdit.getReference()).isEqualTo(mayBeforeEdit.getReference());
        assertThat(mayAfterEdit.getDueDate()).isEqualTo(LocalDate.of(2026, 5, 15));
        assertThat(mayAfterEdit.getProviderPaymentLinkId()).isEqualTo(mayBeforeEdit.getProviderPaymentLinkId());

        // Client pays the original link for 119.900 -> confirms PAID with ZERO discrepancy
        harness.nextParsedWebhook.set(new NormalizedPaymentEvent(
                PaymentProvider.WOMPI,
                "evt-may-1",
                "transaction.updated",
                "tx-may-1",
                mayBeforeEdit.getProviderPaymentLinkId(),
                mayBeforeEdit.getReference(),
                NormalizedTransactionStatus.APPROVED,
                11_990_000L,
                "COP",
                "PSE",
                "{}"));
        WebhookProcessingResult webhookResult = harness.webhookService.processWebhook("wompi", Map.of(), "{}");
        assertThat(webhookResult).isEqualTo(WebhookProcessingResult.PROCESSED);

        // Editing again after PAID never alters the PAID record
        harness.setBogotaDate(2026, 5, 20);
        harness.profileService.upsertProfile("tienda-demo", profileCommand(179_900L), "admin@rafaga.app");
        BillingChargeDto mayPaid = harness.chargeManagementService
                .listCharges(new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, ChargeStatus.PAID))
                .getFirst();
        assertThat(mayPaid.getAmountCop()).isEqualTo(119_900L);

        // Next month (June 12): emitted with the latest configured amount (179.900)
        harness.setBogotaDate(2026, 6, 12);
        harness.schedulerService.runDailyCycle();

        List<BillingChargeDto> allMonthly = harness.chargeManagementService.listCharges(
                new ChargeFilterCommand("tienda-demo", ChargeType.MONTHLY, null));
        assertThat(allMonthly).hasSize(2);
        BillingChargeDto juneCharge = allMonthly.stream()
                .filter(c -> "2026-06".equals(c.getBillingPeriod()))
                .findFirst()
                .orElseThrow();
        assertThat(juneCharge.getAmountCop()).isEqualTo(179_900L);
        assertThat(juneCharge.getDueDate()).isEqualTo(LocalDate.of(2026, 6, 15));
    }

    private static UpsertBillingProfileCommand profileCommand(long monthlyAmountCop) {
        return UpsertBillingProfileCommand.builder()
                .billingEmail("pagos@tiendademo.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(124_750L)
                .developmentSecondCop(374_250L)
                .monthlyAmountCop(monthlyAmountCop)
                .build();
    }
}
