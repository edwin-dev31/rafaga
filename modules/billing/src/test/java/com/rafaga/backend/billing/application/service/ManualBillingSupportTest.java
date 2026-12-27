package com.rafaga.backend.billing.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.application.command.RequestDevelopmentChargeCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingNotificationRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.port.out.repository.PaymentWebhookEventRepository;
import com.rafaga.backend.billing.application.service.automation.BillingNotificationService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ManualBillingSupportTest {
    private static final Instant NOW = Instant.parse("2026-12-27T15:00:00Z");
    private final BillingDateCalculator dateCalculator =
            new BillingDateCalculator(Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void manualProviderCreatesDevelopmentChargeWithoutWompiOrEmail() {
        BillingProfileRepository profiles = mock(BillingProfileRepository.class);
        BillingChargeRepository charges = mock(BillingChargeRepository.class);
        BillingSettingsService settingsService = mock(BillingSettingsService.class);
        PaymentGatewayRegistry registry = mock(PaymentGatewayRegistry.class);
        PlatformPaymentCredentialsPort creds = mock(PlatformPaymentCredentialsPort.class);
        BillingNotificationService notifications = mock(BillingNotificationService.class);

        BillingProfile profile = BillingProfile.builder()
                .id(UUID.randomUUID())
                .tenantId("tenant-ecomoda")
                .tenantNameSnapshot("Ecomoda")
                .planIdSnapshot("starter")
                .billingEmail("pagos@ecomoda.co")
                .developmentTotalCop(600_000L)
                .developmentFirstCop(300_000L)
                .developmentSecondCop(300_000L)
                .monthlyAmountCop(150_000L)
                .subscriptionStatus(SubscriptionStatus.INACTIVE)
                .createdAt(NOW)
                .createdBy("edwin@rafaga.app")
                .updatedAt(NOW)
                .updatedBy("edwin@rafaga.app")
                .build();
        BillingSettings settings = BillingSettings.builder()
                .id((short) 1)
                .defaultPaymentProvider(PaymentProvider.MANUAL)
                .defaultDevFirstPercent(50)
                .defaultDevSecondPercent(50)
                .defaultDevFirstDueDays(5)
                .defaultDevSecondDueDays(10)
                .monthlyReminderDaysBefore(5)
                .monthlySendDueDayReminder(true)
                .monthlyGraceDays(3)
                .internalAlertEmails(List.of("edwin@rafaga.app"))
                .senderEmail("noreply@rafaga.app")
                .timezone("America/Bogota")
                .planDefaults(BillingSettings.defaults(NOW).getPlanDefaults())
                .updatedAt(NOW)
                .build();

        when(profiles.findByTenantId("tenant-ecomoda")).thenReturn(Optional.of(profile));
        when(charges.existsActiveOrPaidDevelopmentCharge("tenant-ecomoda", ChargeType.DEVELOPMENT_FIRST))
                .thenReturn(false);
        when(settingsService.loadSettings()).thenReturn(settings);
        when(charges.save(any(BillingCharge.class))).thenAnswer(inv -> inv.getArgument(0));

        DevelopmentBillingService service = new DevelopmentBillingService(
                profiles, charges, settingsService, registry, creds, notifications, dateCalculator);

        BillingChargeDto result = service.requestFirstInstallment(
                "tenant-ecomoda", new RequestDevelopmentChargeCommand(null, null), "edwin@rafaga.app");

        assertThat(result.getPaymentProvider()).isEqualTo("MANUAL");
        assertThat(result.getProviderPaymentUrl()).isNull();
        assertThat(result.getStatus()).isEqualTo("PENDING");
        assertThat(result.getAmountCop()).isEqualTo(300_000L);
        assertThat(result.getEmailSent()).isFalse();
        verify(registry, never()).getClient(any());
        verify(notifications, never()).sendIdempotent(any(), any());
    }

    @Test
    void markChargePaidTransitionsPendingManualChargeAndRejectsAlreadyPaidOrManualResend() {
        BillingChargeRepository charges = mock(BillingChargeRepository.class);
        BillingProfileRepository profiles = mock(BillingProfileRepository.class);
        BillingNotificationRepository notifRepo = mock(BillingNotificationRepository.class);
        PaymentWebhookEventRepository webhookRepo = mock(PaymentWebhookEventRepository.class);
        BillingSettingsService settingsService = mock(BillingSettingsService.class);
        BillingNotificationService notifications = mock(BillingNotificationService.class);

        UUID chargeId = UUID.randomUUID();
        BillingCharge charge = BillingCharge.builder()
                .id(chargeId)
                .tenantId("tenant-ecomoda")
                .billingProfileId(UUID.randomUUID())
                .chargeType(ChargeType.MONTHLY)
                .status(ChargeStatus.PENDING)
                .billingPeriod("2026-12")
                .concept("Suscripción mensual Ráfaga 2026-12 - Ecomoda")
                .amountCop(150_000L)
                .currency("COP")
                .issueDate(LocalDate.of(2026, 12, 22))
                .dueDate(LocalDate.of(2026, 12, 27))
                .reference("RFG-M-202612-12345678")
                .paymentProvider(PaymentProvider.MANUAL)
                .createdAt(NOW)
                .createdBy("edwin@rafaga.app")
                .updatedAt(NOW)
                .build();

        when(charges.findById(chargeId)).thenReturn(Optional.of(charge));
        when(charges.save(any(BillingCharge.class))).thenAnswer(inv -> inv.getArgument(0));

        ChargeManagementService service = new ChargeManagementService(
                charges, profiles, notifRepo, webhookRepo, settingsService, notifications, dateCalculator);

        assertThatThrownBy(() -> service.resendChargeLink(chargeId, "edwin@rafaga.app"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_CHARGE_NOT_RESENDABLE);

        BillingChargeDto paid = service.markChargePaid(chargeId, "QR_BREB", "COMP-9981", false, "edwin@rafaga.app");
        assertThat(paid.getStatus()).isEqualTo("PAID");
        assertThat(paid.getPaymentMethodType()).isEqualTo("QR_BREB");
        assertThat(paid.getProviderTransactionId()).isEqualTo("COMP-9981");
        assertThat(paid.getPaidAt()).isEqualTo(NOW);

        assertThatThrownBy(() -> service.markChargePaid(chargeId, null, null, false, "edwin@rafaga.app"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_CHARGE_NOT_PAYABLE);
    }
}
