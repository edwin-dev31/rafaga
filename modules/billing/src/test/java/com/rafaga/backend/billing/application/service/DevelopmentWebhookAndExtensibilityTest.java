package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.application.command.RequestDevelopmentChargeCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.BillingProfileDetailDto;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Task 9.3: Development installment independence, webhook idempotency/discrepancies,
 * Resend retry recovery, and provider-agnostic extensibility via PaymentGatewayRegistry.
 */
class DevelopmentWebhookAndExtensibilityTest {

    private InMemoryBillingTestHarness harness;

    @BeforeEach
    void setUp() {
        harness = new InMemoryBillingTestHarness();
        harness.registerTenant("tienda-pro", "Tienda Pro", "pro");
        harness.setBogotaDate(2026, 5, 10);

        harness.profileService.upsertProfile("tienda-pro", UpsertBillingProfileCommand.builder()
                .billingEmail("pagos@tiendapro.co")
                .developmentTotalCop(799_000L)
                .developmentFirstCop(199_750L)
                .developmentSecondCop(599_250L)
                .monthlyAmountCop(219_900L)
                .build(), "admin@rafaga.app");
    }

    @Test
    void developmentInstallmentsAndSubscriptionRemainIndependent() {
        // Creating profile sends ZERO emails and creates ZERO charges
        assertThat(harness.sentEmails).isEmpty();
        assertThat(harness.chargesById).isEmpty();

        // Request 1st dev installment manually
        BillingChargeDto first = harness.developmentBillingService.requestFirstInstallment(
                "tienda-pro", new RequestDevelopmentChargeCommand(null, null), "admin@rafaga.app");
        assertThat(first.getAmountCop()).isEqualTo(199_750L);
        assertThat(first.getEmailSent()).isTrue();

        // Duplicate 1st dev request rejected with 409
        assertThatThrownBy(() -> harness.developmentBillingService.requestFirstInstallment(
                "tienda-pro", null, "admin@rafaga.app"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_DEVELOPMENT_CHARGE_ALREADY_EXISTS);

        // Paying 1st dev installment does NOT trigger 2nd dev nor activate subscription
        harness.nextParsedWebhook.set(approvedEvent("evt-d1", "tx-d1", first, first.getAmountCop() * 100));
        assertThat(harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isEqualTo(WebhookProcessingResult.PROCESSED);

        BillingProfileDetailDto detail = harness.profileService.getProfileDetail("tienda-pro");
        assertThat(detail.getDevelopmentFirstStatus()).isEqualTo("PAID");
        assertThat(detail.getDevelopmentSecondStatus()).isEqualTo("NOT_ACTIVATED");
        assertThat(detail.getSubscriptionStatus()).isEqualTo(SubscriptionStatus.INACTIVE.name());
    }

    @Test
    void handlesDuplicateDeclinedInvalidSignatureAndDiscrepancyWebhooks() {
        BillingChargeDto second = harness.developmentBillingService.requestSecondInstallment(
                "tienda-pro", null, "admin@rafaga.app");
        int emailsAfterIssue = harness.sentEmails.size();

        // Invalid signature -> 401
        harness.rejectNextWebhookSignature.set(true);
        assertThatThrownBy(() -> harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_WEBHOOK_INVALID_SIGNATURE);

        // DECLINED -> IGNORED, never marks PAID
        harness.nextParsedWebhook.set(new NormalizedPaymentEvent(
                PaymentProvider.WOMPI, "evt-declined", "transaction.updated", "tx-dec",
                second.getProviderPaymentLinkId(), second.getReference(),
                NormalizedTransactionStatus.DECLINED, second.getAmountCop() * 100, "COP", "CARD", "{}"));
        assertThat(harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isEqualTo(WebhookProcessingResult.IGNORED);
        assertThat(harness.chargesById.get(second.getId()).getStatus().name()).isEqualTo("PENDING");

        // Amount mismatch -> DISCREPANCY + internal alert ONLY, charge remains PENDING
        harness.nextParsedWebhook.set(approvedEvent("evt-mismatch", "tx-mis", second, 100L));
        assertThat(harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isEqualTo(WebhookProcessingResult.DISCREPANCY);
        assertThat(harness.chargesById.get(second.getId()).getStatus().name()).isEqualTo("PENDING");
        assertThat(harness.sentEmails.getLast().getRecipients())
                .containsExactly("edwin@rafaga.app", "sergio@rafaga.app");

        // Valid APPROVED -> PROCESSED; redelivery -> DUPLICATE with zero extra emails
        harness.nextParsedWebhook.set(approvedEvent("evt-ok", "tx-ok", second, second.getAmountCop() * 100));
        assertThat(harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isEqualTo(WebhookProcessingResult.PROCESSED);
        int emailsAfterPaid = harness.sentEmails.size();
        assertThat(emailsAfterPaid).isGreaterThan(emailsAfterIssue);

        assertThat(harness.webhookService.processWebhook("wompi", Map.of(), "{}"))
                .isEqualTo(WebhookProcessingResult.DUPLICATE);
        assertThat(harness.sentEmails).hasSize(emailsAfterPaid);
    }

    @Test
    void retriesFailedResendNotificationOnNextSchedulerCycleWithoutRollingBackCharge() {
        harness.failEmailDelivery.set(true);
        BillingChargeDto charge = harness.developmentBillingService.requestFirstInstallment(
                "tienda-pro", null, "admin@rafaga.app");
        assertThat(charge.getEmailSent()).isFalse();
        assertThat(harness.chargesById).containsKey(charge.getId());

        // Resend recovers on next scheduler run
        harness.failEmailDelivery.set(false);
        int retried = harness.schedulerService.runDailyCycle().failedNotificationsRetried();
        assertThat(retried).isEqualTo(1);
        assertThat(harness.sentEmails).hasSize(1);
        assertThat(harness.sentEmails.getFirst().getRecipients()).containsExactly("pagos@tiendapro.co");
    }

    private static NormalizedPaymentEvent approvedEvent(
            String key,
            String txId,
            BillingChargeDto charge,
            long amountInMinorUnits) {
        return new NormalizedPaymentEvent(
                PaymentProvider.WOMPI,
                key,
                "transaction.updated",
                txId,
                charge.getProviderPaymentLinkId(),
                charge.getReference(),
                NormalizedTransactionStatus.APPROVED,
                amountInMinorUnits,
                "COP",
                "NEQUI",
                "{}");
    }
}
