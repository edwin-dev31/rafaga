package com.rafaga.backend.billing.domain.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.vo.BillingSettingsUpdate;
import com.rafaga.backend.billing.domain.model.vo.CommercialTerms;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class BillingDomainModelTest {

    private static final Instant NOW = Instant.parse("2026-05-10T13:00:00Z");

    @Test
    void enforcesChargeStatusTransitions() {
        assertThat(ChargeStatus.PENDING.canTransitionTo(ChargeStatus.PAID)).isTrue();
        assertThat(ChargeStatus.PENDING.canTransitionTo(ChargeStatus.OVERDUE)).isTrue();
        assertThat(ChargeStatus.PENDING.canTransitionTo(ChargeStatus.CANCELLED)).isTrue();
        assertThat(ChargeStatus.OVERDUE.canTransitionTo(ChargeStatus.PAID)).isTrue();
        assertThat(ChargeStatus.OVERDUE.canTransitionTo(ChargeStatus.CANCELLED)).isTrue();
        assertThat(ChargeStatus.OVERDUE.canTransitionTo(ChargeStatus.PENDING)).isFalse();
        assertThat(ChargeStatus.PAID.canTransitionTo(ChargeStatus.CANCELLED)).isFalse();
        assertThat(ChargeStatus.CANCELLED.canTransitionTo(ChargeStatus.PAID)).isFalse();
    }

    @Test
    void preventsCancellingPaidCharge() {
        BillingCharge charge = BillingCharge.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-1")
                .billingProfileId(UUID.randomUUID())
                .chargeType(ChargeType.MONTHLY)
                .status(ChargeStatus.PENDING)
                .billingPeriod("2026-05")
                .concept("Mensualidad 2026-05")
                .amountCop(119_900L)
                .issueDate(LocalDate.of(2026, 5, 12))
                .dueDate(LocalDate.of(2026, 5, 15))
                .reference("RFG-M-202605-abc12345")
                .paymentProvider(PaymentProvider.WOMPI)
                .providerPaymentLinkId("link_123")
                .providerPaymentUrl("https://checkout.wompi.co/l/link_123")
                .createdAt(NOW)
                .createdBy("admin@rafaga.app")
                .updatedAt(NOW)
                .build();

        assertThat(charge.amountInMinorUnits()).isEqualTo(11_990_000L);
        charge.markPaid("tx-1", "PSE", NOW.plusSeconds(60));
        assertThat(charge.getStatus()).isEqualTo(ChargeStatus.PAID);
        assertThat(charge.isResendable()).isFalse();

        assertThatThrownBy(() -> charge.cancel("mistake", NOW.plusSeconds(120)))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_CHARGE_NOT_CANCELLABLE);
    }

    @Test
    void validatesProfileSplitAndLocksFirstDevelopmentAfterIssuance() {
        CommercialTerms invalidSplit = CommercialTerms.builder()
                .tenantNameSnapshot("Tienda Demo")
                .planIdSnapshot("starter")
                .billingEmail("pagos@demo.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(100_000L)
                .developmentSecondCop(100_000L)
                .monthlyAmountCop(119_900L)
                .build();

        assertThatThrownBy(() -> BillingProfile.create("tenant-1", invalidSplit, "admin", NOW))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_DEVELOPMENT_SPLIT_INVALID);

        CommercialTerms validTerms = CommercialTerms.builder()
                .tenantNameSnapshot("Tienda Demo")
                .planIdSnapshot("starter")
                .billingEmail("pagos@demo.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(124_750L)
                .developmentSecondCop(374_250L)
                .monthlyAmountCop(119_900L)
                .build();

        BillingProfile profile = BillingProfile.create("tenant-1", validTerms, "admin", NOW);
        assertThat(profile.getSubscriptionStatus()).isEqualTo(SubscriptionStatus.INACTIVE);

        CommercialTerms modifiedFirst = CommercialTerms.builder()
                .tenantNameSnapshot("Tienda Demo")
                .planIdSnapshot("starter")
                .billingEmail("pagos@demo.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(200_000L)
                .developmentSecondCop(299_000L)
                .monthlyAmountCop(149_900L)
                .build();

        assertThatThrownBy(() -> profile.updateCommercialTerms(modifiedFirst, true, "admin", NOW.plusSeconds(10)))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_DEVELOPMENT_FIRST_LOCKED);
    }

    @Test
    void validatesSettingsPercentageSumAndNotificationRetryExhaustion() {
        BillingSettings settings = BillingSettings.defaults(NOW);
        assertThat(settings.getInternalAlertEmails()).containsExactly("edwin@rafaga.app", "sergio@rafaga.app");

        BillingSettingsUpdate invalidUpdate = BillingSettingsUpdate.builder()
                .defaultPaymentProvider(PaymentProvider.WOMPI)
                .defaultDevFirstPercent(30)
                .defaultDevSecondPercent(80)
                .defaultDevFirstDueDays(2)
                .defaultDevSecondDueDays(3)
                .monthlyReminderDaysBefore(3)
                .monthlySendDueDayReminder(true)
                .monthlyGraceDays(1)
                .internalAlertEmails(List.of("edwin@rafaga.app"))
                .senderEmail("facturacion@rafaga.app")
                .timezone("America/Bogota")
                .planDefaults(settings.getPlanDefaults())
                .build();

        assertThatThrownBy(() -> settings.update(invalidUpdate, "admin", NOW))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_SETTINGS_INVALID);

        BillingNotification notification = BillingNotification.pending(
                UUID.randomUUID(), "tenant-1", NotificationType.MONTHLY_CHARGE_REQUEST,
                List.of("pagos@demo.co"), "Cobro", "key-1", NOW);
        notification.markFailed("503", 2, NOW);
        assertThat(notification.getStatus()).isEqualTo(NotificationStatus.FAILED);
        notification.markFailed("503", 2, NOW.plusSeconds(60));
        assertThat(notification.getStatus()).isEqualTo(NotificationStatus.EXHAUSTED);
    }
}
