package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.application.command.ActivateSubscriptionCommand;
import com.rafaga.backend.billing.application.command.PaymentHistoryFilterCommand;
import com.rafaga.backend.billing.application.command.UpdateBillingSettingsCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDetailDto;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.BillingProfileSummaryDto;
import com.rafaga.backend.billing.application.dto.BillingSettingsDto;
import com.rafaga.backend.billing.application.dto.result.NotificationResendResultDto;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ChargeManagementAndSettingsTest {

    private InMemoryBillingTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = new InMemoryBillingTestHarness();
        harness.registerTenant("tienda-1", "Tienda Uno", "starter");
        harness.setBogotaDate(2026, 5, 10);

        harness.profileService.upsertProfile("tienda-1", UpsertBillingProfileCommand.builder()
                .billingEmail("pagos@tienda1.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(124_750L)
                .developmentSecondCop(374_250L)
                .monthlyAmountCop(119_900L)
                .notes("Inicial")
                .build(), "admin@rafaga.app");
    }

    @Test
    void updatesGlobalSettingsAndListsProfilesWithSummary() {
        BillingSettingsDto updated = harness.settingsService.updateSettings(UpdateBillingSettingsCommand.builder()
                .defaultPaymentProvider(PaymentProvider.WOMPI)
                .defaultDevFirstPercent(30)
                .defaultDevSecondPercent(70)
                .defaultDevFirstDueDays(3)
                .defaultDevSecondDueDays(5)
                .monthlyReminderDaysBefore(4)
                .monthlySendDueDayReminder(true)
                .monthlyGraceDays(2)
                .internalAlertEmails(List.of("edwin@rafaga.app", "ops@rafaga.app"))
                .senderEmail("facturacion@rafaga.app")
                .timezone("America/Bogota")
                .planDefaults(Map.of("starter", new PlanDefaultPricing(500_000L, 125_000L)))
                .build(), "admin@rafaga.app");

        assertThat(updated.getDefaultDevFirstPercent()).isEqualTo(30);
        assertThat(updated.getInternalAlertEmails()).containsExactly("edwin@rafaga.app", "ops@rafaga.app");
        assertThat(harness.settingsService.getSettings().getMonthlyGraceDays()).isEqualTo(2);

        harness.subscriptionBillingService.activate(
                "tienda-1", new ActivateSubscriptionCommand(119_900L, LocalDate.of(2026, 5, 15), 15), "admin");

        List<BillingProfileSummaryDto> active = harness.profileService.listProfiles(SubscriptionStatus.ACTIVE, false);
        assertThat(active).hasSize(1);
        assertThat(active.getFirst().getTenantId()).isEqualTo("tienda-1");
        assertThat(harness.profileService.listProfiles(SubscriptionStatus.PAUSED, null)).isEmpty();

        harness.subscriptionBillingService.deactivate("tienda-1", "admin");
        assertThat(harness.profileService.listProfiles(SubscriptionStatus.PAUSED, null)).hasSize(1);
    }

    @Test
    void resendsCancelsInspectsDetailAndListsPaidHistory() {
        BillingChargeDto first = harness.developmentBillingService.requestFirstInstallment("tienda-1", null, "admin");

        // Resend link for PENDING charge
        NotificationResendResultDto resend = harness.chargeManagementService.resendChargeLink(first.getId(), "admin");
        assertThat(resend.status()).isEqualTo("SENT");

        // Pay charge via webhook and verify detail + payment history
        harness.nextParsedWebhook.set(new NormalizedPaymentEvent(
                PaymentProvider.WOMPI, "evt-paid-1", "transaction.updated", "tx-paid-1",
                first.getProviderPaymentLinkId(), first.getReference(),
                NormalizedTransactionStatus.APPROVED, first.getAmountCop() * 100, "COP", "CARD", "{}"));
        harness.webhookService.processWebhook("wompi", Map.of(), "{}");

        BillingChargeDetailDto detail = harness.chargeManagementService.getChargeDetail(first.getId());
        assertThat(detail.getTenantName()).isEqualTo("Tienda Uno");
        assertThat(detail.getNotifications()).hasSizeGreaterThanOrEqualTo(3);
        assertThat(detail.getWebhookEvents()).hasSize(1);

        List<BillingChargeDto> payments = harness.chargeManagementService.listPayments(
                new PaymentHistoryFilterCommand("tienda-1", LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 31)));
        assertThat(payments).hasSize(1);

        // Paid charge cannot be resent or cancelled
        assertThatThrownBy(() -> harness.chargeManagementService.resendChargeLink(first.getId(), "admin"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_CHARGE_NOT_RESENDABLE);

        // Second charge can be cancelled
        BillingChargeDto second = harness.developmentBillingService.requestSecondInstallment("tienda-1", null, "admin");
        BillingChargeDto cancelled = harness.chargeManagementService.cancelCharge(second.getId(), "Ajuste", "admin");
        assertThat(cancelled.getStatus()).isEqualTo("CANCELLED");
        assertThat(cancelled.getCancelReason()).contains("Ajuste");
    }
}
