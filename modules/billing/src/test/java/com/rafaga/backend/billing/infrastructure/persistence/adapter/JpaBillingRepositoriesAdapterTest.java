package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingNotification;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.billing.domain.model.vo.CommercialTerms;
import com.rafaga.backend.billing.domain.model.vo.SubscriptionActivation;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingChargeEntity;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingNotificationEntity;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingProfileEntity;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingSettingsEntity;
import com.rafaga.backend.billing.infrastructure.persistence.entity.PaymentWebhookEventEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingChargeJpaRepository;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingNotificationJpaRepository;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingProfileJpaRepository;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingSettingsJpaRepository;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.PaymentWebhookEventJpaRepository;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import tools.jackson.databind.ObjectMapper;

class JpaBillingRepositoriesAdapterTest {

    private static final Instant NOW = Instant.parse("2026-05-12T13:00:00Z");
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void mapsBillingSettingsRoundTrip() {
        BillingSettingsJpaRepository jpa = mock(BillingSettingsJpaRepository.class);
        when(jpa.save(any(BillingSettingsEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        JpaBillingSettingsRepository adapter = new JpaBillingSettingsRepository(jpa, objectMapper);

        BillingSettings saved = adapter.save(BillingSettings.defaults(NOW));
        assertThat(saved.getDefaultPaymentProvider()).isEqualTo(PaymentProvider.WOMPI);
        assertThat(saved.getInternalAlertEmails()).containsExactly("edwin@rafaga.app", "sergio@rafaga.app");
        assertThat(saved.getPlanDefaults()).containsKeys("starter", "pro", "enterprise");

        BillingSettingsEntity entity = BillingSettingsEntity.builder()
                .id(BillingSettings.SINGLETON_ID)
                .defaultPaymentProvider("WOMPI")
                .defaultDevFirstPercent((short) 25)
                .defaultDevSecondPercent((short) 75)
                .defaultDevFirstDueDays((short) 2)
                .defaultDevSecondDueDays((short) 3)
                .monthlyReminderDaysBefore((short) 3)
                .monthlySendDueDayReminder(true)
                .monthlyGraceDays((short) 1)
                .internalAlertEmailsJson("[\"edwin@rafaga.app\"]")
                .senderEmail("facturacion@rafaga.app")
                .timezone("America/Bogota")
                .planDefaultsJson("{\"starter\":{\"developmentTotalCop\":499000,\"monthlyAmountCop\":119900}}")
                .updatedAt(NOW)
                .build();
        when(jpa.findById(BillingSettings.SINGLETON_ID)).thenReturn(Optional.of(entity));
        assertThat(adapter.findSingleton()).isPresent();
    }

    @Test
    void mapsBillingProfileRoundTripAndQueries() {
        BillingProfileJpaRepository jpa = mock(BillingProfileJpaRepository.class);
        when(jpa.save(any(BillingProfileEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        JpaBillingProfileRepository adapter = new JpaBillingProfileRepository(jpa);

        BillingProfile profile = BillingProfile.create("tenant-1", CommercialTerms.builder()
                .tenantNameSnapshot("Tienda 1")
                .planIdSnapshot("starter")
                .billingEmail("pagos@t1.co")
                .developmentTotalCop(499_000L)
                .developmentFirstCop(124_750L)
                .developmentSecondCop(374_250L)
                .monthlyAmountCop(119_900L)
                .build(), "admin", NOW);
        profile.activateSubscription(SubscriptionActivation.builder()
                .firstBillingDate(LocalDate.of(2026, 5, 15))
                .billingDayOfMonth(15)
                .build(), "admin", NOW);

        BillingProfile saved = adapter.save(profile);
        assertThat(saved.getTenantId()).isEqualTo("tenant-1");
        assertThat(saved.getSubscriptionStatus()).isEqualTo(SubscriptionStatus.ACTIVE);
        assertThat(saved.getBillingDayOfMonth()).isEqualTo(15);

        BillingProfileEntity entity = BillingProfileEntity.builder()
                .id(saved.getId()).tenantId("tenant-1").tenantNameSnapshot("Tienda 1")
                .planIdSnapshot("starter").billingEmail("pagos@t1.co")
                .developmentTotalCop(499_000L).developmentFirstCop(124_750L).developmentSecondCop(374_250L)
                .monthlyAmountCop(119_900L).subscriptionStatus("ACTIVE")
                .billingDayOfMonth((short) 15).nextDueDate(LocalDate.of(2026, 5, 15))
                .createdAt(NOW).createdBy("admin").updatedAt(NOW).updatedBy("admin").build();
        when(jpa.findByTenantId("tenant-1")).thenReturn(Optional.of(entity));
        when(jpa.findAll()).thenReturn(List.of(entity));
        when(jpa.findBySubscriptionStatusAndNextDueDateLessThanEqual("ACTIVE", LocalDate.of(2026, 5, 15)))
                .thenReturn(List.of(entity));

        assertThat(adapter.findByTenantId("tenant-1")).isPresent();
        assertThat(adapter.findAll()).hasSize(1);
        assertThat(adapter.findActiveDueForEmission(LocalDate.of(2026, 5, 15))).hasSize(1);
    }

    @Test
    void mapsBillingChargeRoundTripAndAllQueries() {
        BillingChargeJpaRepository jpa = mock(BillingChargeJpaRepository.class);
        when(jpa.save(any(BillingChargeEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        JpaBillingChargeRepository adapter = new JpaBillingChargeRepository(jpa);

        UUID id = UUID.randomUUID();
        BillingCharge charge = BillingCharge.builder()
                .id(id).tenantId("tenant-1").billingProfileId(UUID.randomUUID())
                .chargeType(ChargeType.MONTHLY).status(ChargeStatus.PENDING)
                .billingPeriod("2026-05").concept("Mensualidad 2026-05")
                .amountCop(119_900L).currency("COP")
                .issueDate(LocalDate.of(2026, 5, 12)).dueDate(LocalDate.of(2026, 5, 15))
                .reference("RFG-M-202605-12345678").paymentProvider(PaymentProvider.WOMPI)
                .providerPaymentLinkId("link_1").providerPaymentUrl("https://checkout.wompi.co/l/link_1")
                .createdAt(NOW).createdBy("system").updatedAt(NOW).build();

        BillingCharge saved = adapter.save(charge);
        assertThat(saved.getId()).isEqualTo(id);
        assertThat(saved.getAmountCop()).isEqualTo(119_900L);

        BillingChargeEntity entity = BillingChargeEntity.builder()
                .id(id).tenantId("tenant-1").billingProfileId(charge.getBillingProfileId())
                .chargeType("MONTHLY").status("PENDING").billingPeriod("2026-05")
                .concept("Mensualidad 2026-05").amountCop(119_900L).currency("COP")
                .issueDate(LocalDate.of(2026, 5, 12)).dueDate(LocalDate.of(2026, 5, 15))
                .reference("RFG-M-202605-12345678").paymentProvider("WOMPI")
                .providerPaymentLinkId("link_1").providerPaymentUrl("https://checkout.wompi.co/l/link_1")
                .createdAt(NOW).createdBy("system").updatedAt(NOW).build();

        when(jpa.findById(id)).thenReturn(Optional.of(entity));
        when(jpa.findByPaymentProviderAndProviderPaymentLinkId("WOMPI", "link_1")).thenReturn(Optional.of(entity));
        when(jpa.findByReference("RFG-M-202605-12345678")).thenReturn(Optional.of(entity));
        when(jpa.existsByTenantIdAndChargeTypeAndStatusNot("tenant-1", "DEVELOPMENT_FIRST", "CANCELLED"))
                .thenReturn(true);
        when(jpa.existsByTenantIdAndChargeTypeAndBillingPeriodAndStatusNot(
                "tenant-1", "MONTHLY", "2026-05", "CANCELLED")).thenReturn(true);
        when(jpa.findByTenantIdOrderByCreatedAtDesc("tenant-1")).thenReturn(List.of(entity));
        when(jpa.findAll(any(Specification.class), any(Sort.class))).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            Specification<BillingChargeEntity> spec = inv.getArgument(0);
            @SuppressWarnings("unchecked")
            Root<BillingChargeEntity> root = mock(Root.class);
            @SuppressWarnings("unchecked")
            CriteriaQuery<BillingChargeEntity> query = mock(CriteriaQuery.class);
            CriteriaBuilder cb = mock(CriteriaBuilder.class);
            @SuppressWarnings("unchecked")
            Path<Object> path = mock(Path.class);
            when(root.get(any(String.class))).thenReturn(path);
            when(cb.equal(any(), any())).thenReturn(mock(Predicate.class));
            when(cb.greaterThanOrEqualTo(any(), any(Instant.class))).thenReturn(mock(Predicate.class));
            when(cb.lessThanOrEqualTo(any(), any(Instant.class))).thenReturn(mock(Predicate.class));
            when(cb.and(any(Predicate[].class))).thenReturn(mock(Predicate.class));
            spec.toPredicate(root, query, cb);
            return List.of(entity);
        });
        when(jpa.findByStatusAndDueDate("PENDING", LocalDate.of(2026, 5, 15))).thenReturn(List.of(entity));
        when(jpa.findByStatusAndDueDateLessThanEqual("PENDING", LocalDate.of(2026, 5, 15))).thenReturn(List.of(entity));

        assertThat(adapter.findById(id)).isPresent();
        assertThat(adapter.findByProviderPaymentLinkId(PaymentProvider.WOMPI, "link_1")).isPresent();
        assertThat(adapter.findByReference("RFG-M-202605-12345678")).isPresent();
        assertThat(adapter.existsActiveOrPaidDevelopmentCharge("tenant-1", ChargeType.DEVELOPMENT_FIRST)).isTrue();
        assertThat(adapter.existsActiveOrPaidMonthlyCharge("tenant-1", "2026-05")).isTrue();
        assertThat(adapter.findByTenantId("tenant-1")).hasSize(1);
        assertThat(adapter.findByFilters("tenant-1", ChargeType.MONTHLY, ChargeStatus.PENDING)).hasSize(1);
        assertThat(adapter.findByFilters(null, null, null)).hasSize(1);
        assertThat(adapter.findPendingDueOn(LocalDate.of(2026, 5, 15))).hasSize(1);
        assertThat(adapter.findPendingDueOnOrBefore(LocalDate.of(2026, 5, 15))).hasSize(1);
        assertThat(adapter.findPaid("tenant-1", NOW, NOW)).hasSize(1);
        assertThat(adapter.findPaid(null, null, null)).hasSize(1);
    }

    @Test
    void mapsNotificationAndWebhookEventRoundTrip() {
        BillingNotificationJpaRepository notifJpa = mock(BillingNotificationJpaRepository.class);
        when(notifJpa.save(any(BillingNotificationEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        JpaBillingNotificationRepository notifAdapter = new JpaBillingNotificationRepository(notifJpa, objectMapper);

        UUID chargeId = UUID.randomUUID();
        BillingNotification notification = BillingNotification.pending(
                chargeId, "tenant-1", NotificationType.MONTHLY_CHARGE_REQUEST,
                List.of("pagos@t1.co"), "Cobro", "key-1", NOW);
        BillingNotification savedNotif = notifAdapter.save(notification);
        assertThat(savedNotif.getRecipients()).containsExactly("pagos@t1.co");

        BillingNotificationEntity notifEntity = BillingNotificationEntity.builder()
                .id(savedNotif.getId()).chargeId(chargeId).tenantId("tenant-1")
                .notificationType("MONTHLY_CHARGE_REQUEST").recipientsJson("[\"pagos@t1.co\"]")
                .subject("Cobro").status(NotificationStatus.FAILED.name()).idempotencyKey("key-1")
                .attempts((short) 1).createdAt(NOW).updatedAt(NOW).build();
        when(notifJpa.findByIdempotencyKey("key-1")).thenReturn(Optional.of(notifEntity));
        when(notifJpa.findByChargeIdOrderByCreatedAtDesc(chargeId)).thenReturn(List.of(notifEntity));
        when(notifJpa.findByStatusAndAttemptsLessThan("FAILED", (short) 3)).thenReturn(List.of(notifEntity));

        assertThat(notifAdapter.findByIdempotencyKey("key-1")).isPresent();
        assertThat(notifAdapter.findByChargeId(chargeId)).hasSize(1);
        assertThat(notifAdapter.findRetryableFailed(3)).hasSize(1);

        PaymentWebhookEventJpaRepository eventJpa = mock(PaymentWebhookEventJpaRepository.class);
        when(eventJpa.save(any(PaymentWebhookEventEntity.class))).thenAnswer(inv -> inv.getArgument(0));
        JpaPaymentWebhookEventRepository eventAdapter = new JpaPaymentWebhookEventRepository(eventJpa);

        PaymentWebhookEvent event = PaymentWebhookEvent.builder()
                .id(UUID.randomUUID()).paymentProvider(PaymentProvider.WOMPI)
                .providerEventKey("evt-1").eventType("transaction.updated")
                .providerTransactionId("tx-1").providerPaymentLinkId("link-1")
                .transactionStatus("APPROVED").amountInMinorUnits(11_990_000L).currency("COP")
                .chargeId(chargeId).processingResult(WebhookProcessingResult.PROCESSED)
                .rawPayload("{}").receivedAt(NOW).processedAt(NOW).build();
        PaymentWebhookEvent savedEvent = eventAdapter.save(event);
        assertThat(savedEvent.getProviderEventKey()).isEqualTo("evt-1");

        PaymentWebhookEventEntity eventEntity = PaymentWebhookEventEntity.builder()
                .id(savedEvent.getId()).paymentProvider("WOMPI").providerEventKey("evt-1")
                .eventType("transaction.updated").chargeId(chargeId).processingResult("PROCESSED")
                .rawPayloadJson("{}").receivedAt(NOW).processedAt(NOW).build();
        when(eventJpa.findByPaymentProviderAndProviderEventKey("WOMPI", "evt-1")).thenReturn(Optional.of(eventEntity));
        when(eventJpa.findByChargeIdOrderByReceivedAtDesc(chargeId)).thenReturn(List.of(eventEntity));

        assertThat(eventAdapter.findByProviderAndEventKey(PaymentProvider.WOMPI, "evt-1")).isPresent();
        assertThat(eventAdapter.findByChargeId(chargeId)).hasSize(1);
    }
}
