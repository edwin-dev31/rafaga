package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.billing.application.command.RequestDevelopmentChargeCommand;
import com.rafaga.backend.billing.application.command.UpdateBillingSettingsCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.PublicChargeLookupResponseDto;
import com.rafaga.backend.billing.application.dto.PublicPaymentInfoDto;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class FactusPayBillingFlowTest {

    private InMemoryBillingTestHarness h;

    @BeforeEach
    void setUp() {
        h = new InMemoryBillingTestHarness();
        h.registerTenant("tienda-cafe", "Café Origen", "starter");
        BillingSettings current = h.settingsService.loadSettings();
        h.settingsService.updateSettings(
                UpdateBillingSettingsCommand.builder()
                        .defaultPaymentProvider(PaymentProvider.FACTUS_PAY)
                        .defaultDevFirstPercent(current.getDefaultDevFirstPercent())
                        .defaultDevSecondPercent(current.getDefaultDevSecondPercent())
                        .defaultDevFirstDueDays(current.getDefaultDevFirstDueDays())
                        .defaultDevSecondDueDays(current.getDefaultDevSecondDueDays())
                        .monthlyReminderDaysBefore(current.getMonthlyReminderDaysBefore())
                        .monthlySendDueDayReminder(current.isMonthlySendDueDayReminder())
                        .monthlyGraceDays(current.getMonthlyGraceDays())
                        .internalAlertEmails(current.getInternalAlertEmails())
                        .senderEmail(current.getSenderEmail())
                        .timezone(current.getTimezone())
                        .planDefaults(current.getPlanDefaults())
                        .build(),
                "super-admin");

        h.profileService.upsertProfile(
                "tienda-cafe",
                UpsertBillingProfileCommand.builder()
                        .billingEmail("pagos@cafeorigen.co")
                        .customerDocumentNumber("901234567")
                        .developmentTotalCop(499_000L)
                        .developmentFirstCop(124_750L)
                        .developmentSecondCop(374_250L)
                        .monthlyAmountCop(119_900L)
                        .notes("Cliente piloto FactusPay")
                        .build(),
                "super-admin");
    }

    @Test
    void issuesFactusPayChargeSupportsLookupQrRenewalAndWebhookReconciliation() {
        BillingChargeDto charge = h.developmentBillingService.requestFirstInstallment(
                "tienda-cafe", new RequestDevelopmentChargeCommand(null, null), "super-admin");

        assertThat(charge.getPaymentProvider()).isEqualTo("FACTUS_PAY");
        assertThat(charge.getProviderPaymentUrl()).isEqualTo("https://pay.test/" + charge.getReference());
        assertThat(charge.getProviderPaymentKey()).isEqualTo("@BREB_KEY_1");
        assertThat(charge.getProviderQrExpiresAt()).isNotNull();

        // Lookup by document number (NIT/cedula), tenantId, and direct reference
        PublicChargeLookupResponseDto byDoc = h.publicPaymentService.lookupPayableCharges("901234567");
        assertThat(byDoc.charges()).hasSize(1);
        assertThat(byDoc.charges().getFirst().getReference()).isEqualTo(charge.getReference());

        PublicChargeLookupResponseDto byTenant = h.publicPaymentService.lookupPayableCharges("tienda-cafe");
        assertThat(byTenant.charges()).hasSize(1);

        PublicChargeLookupResponseDto byRef = h.publicPaymentService.lookupPayableCharges(charge.getReference());
        assertThat(byRef.charges()).hasSize(1);

        // Fetch public payment info while QR is still valid -> no renewal call
        PublicPaymentInfoDto activeInfo = h.publicPaymentService.getPaymentInfo(charge.getReference());
        assertThat(activeInfo.getQrCodeDataUri()).isEqualTo("data:image/png;base64,QR_1");
        assertThat(activeInfo.getPaymentKey()).isEqualTo("@BREB_KEY_1");
        assertThat(h.factusCreateCount.get()).isEqualTo(1);

        // Advance clock past expiration -> auto-renews QR with same reference & amount
        h.currentInstant.set(charge.getProviderQrExpiresAt().plusSeconds(60));
        PublicPaymentInfoDto renewedInfo = h.publicPaymentService.getPaymentInfo(charge.getReference());
        assertThat(h.factusCreateCount.get()).isEqualTo(2);
        assertThat(renewedInfo.getQrCodeDataUri()).isEqualTo("data:image/png;base64,QR_2");
        assertThat(renewedInfo.getPaymentKey()).isEqualTo("@BREB_KEY_2");

        // Process FactusPay webhook
        h.nextParsedWebhook.set(new NormalizedPaymentEvent(
                PaymentProvider.FACTUS_PAY,
                "collection.paid:" + charge.getReference(),
                "collection.paid",
                "factuspay:" + charge.getReference(),
                charge.getReference(),
                charge.getReference(),
                NormalizedTransactionStatus.APPROVED,
                12_475_000L,
                "COP",
                "BRE_B",
                "{\"data\":{\"status\":\"paid\"}}"));

        WebhookProcessingResult first = h.webhookService.processWebhook(
                "factus_pay", Map.of(), Map.of("key", "events_test"), "{\"data\":{\"status\":\"paid\"}}");
        WebhookProcessingResult duplicate = h.webhookService.processWebhook(
                "factus_pay", Map.of(), Map.of("key", "events_test"), "{\"data\":{\"status\":\"paid\"}}");

        assertThat(first).isEqualTo(WebhookProcessingResult.PROCESSED);
        assertThat(duplicate).isEqualTo(WebhookProcessingResult.DUPLICATE);

        // Once paid, public lookup no longer returns the charge and payment-info reports PAID
        assertThat(h.publicPaymentService.lookupPayableCharges("901234567").charges()).isEmpty();
        PublicPaymentInfoDto paidInfo = h.publicPaymentService.getPaymentInfo(charge.getReference());
        assertThat(paidInfo.getStatus()).isEqualTo("PAID");
        assertThat(paidInfo.getQrCodeDataUri()).isNull();
    }

    @Test
    void schedulerReconcilesPaidFactusPayChargeWhenWebhookWasMissed() {
        BillingChargeDto charge = h.developmentBillingService.requestFirstInstallment(
                "tienda-cafe", new RequestDevelopmentChargeCommand(null, null), "super-admin");

        // Simulate FactusPay marking the collection as paid remotely without webhook reaching Rafaga
        Instant paidAt = h.currentInstant.get().plusSeconds(300);
        h.factusRemoteCollections.put(
                charge.getReference(),
                new PaymentCollectionStatus(
                        PaymentProvider.FACTUS_PAY,
                        charge.getReference(),
                        NormalizedTransactionStatus.APPROVED,
                        12_475_000L,
                        "COP",
                        "@BREB_KEY_1",
                        null,
                        null,
                        paidAt,
                        "Maria Lopez",
                        "CC",
                        "10203040"));

        h.schedulerService.runDailyCycle();

        PublicPaymentInfoDto info = h.publicPaymentService.getPaymentInfo(charge.getReference());
        assertThat(info.getStatus()).isEqualTo("PAID");
        assertThat(info.getPaidAt()).isEqualTo(paidAt);
    }
}
