package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.TenantLookupPort;
import com.rafaga.backend.billing.application.port.out.TenantSummary;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailSender;
import com.rafaga.backend.billing.application.port.out.email.EmailDeliveryException;
import com.rafaga.backend.billing.application.port.out.email.EmailSendResult;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingNotificationRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingSettingsRepository;
import com.rafaga.backend.billing.application.port.out.repository.PaymentWebhookEventRepository;
import com.rafaga.backend.billing.application.service.automation.BillingNotificationService;
import com.rafaga.backend.billing.application.service.automation.BillingSchedulerService;
import com.rafaga.backend.billing.application.service.automation.BillingWebhookService;
import com.rafaga.backend.billing.application.service.automation.FactusPayCollectionReconciler;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingNotification;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.billing.infrastructure.resend.BillingEmailTemplateRenderer;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentCollectionQueryClient;
import com.rafaga.backend.payments.spi.port.PaymentGatewayClient;
import com.rafaga.backend.payments.spi.port.PaymentWebhookVerifier;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Deterministic in-memory harness wiring all 8 real billing application services
 * with a controllable Bogota clock, stub payment gateway, and capturing email sender.
 */
final class InMemoryBillingTestHarness {

    static final ZoneId BOGOTA = ZoneId.of("America/Bogota");

    final AtomicReference<Instant> currentInstant = new AtomicReference<>(Instant.parse("2026-05-10T13:00:00Z"));
    final Map<String, TenantSummary> tenants = new LinkedHashMap<>();
    final AtomicReference<BillingSettings> settingsStore = new AtomicReference<>();
    final Map<String, BillingProfile> profilesByTenant = new LinkedHashMap<>();
    final Map<UUID, BillingCharge> chargesById = new LinkedHashMap<>();
    final Map<UUID, BillingNotification> notificationsById = new LinkedHashMap<>();
    final Map<String, PaymentWebhookEvent> eventsByKey = new LinkedHashMap<>();
    final List<BillingEmailMessage> sentEmails = new ArrayList<>();
    final AtomicBoolean failEmailDelivery = new AtomicBoolean(false);
    final AtomicInteger linkSeq = new AtomicInteger(1);
    final AtomicReference<NormalizedPaymentEvent> nextParsedWebhook = new AtomicReference<>();
    final AtomicBoolean rejectNextWebhookSignature = new AtomicBoolean(false);
    final Map<String, PaymentCollectionStatus> factusRemoteCollections = new LinkedHashMap<>();
    final AtomicInteger factusCreateCount = new AtomicInteger(0);

    final BillingDateCalculator dateCalculator;
    final BillingSettingsService settingsService;
    final BillingProfileService profileService;
    final BillingNotificationService notificationService;
    final DevelopmentBillingService developmentBillingService;
    final SubscriptionBillingService subscriptionBillingService;
    final ChargeManagementService chargeManagementService;
    final BillingWebhookService webhookService;
    final BillingPublicPaymentService publicPaymentService;
    final FactusPayCollectionReconciler factusPayCollectionReconciler;
    final BillingSchedulerService schedulerService;

    InMemoryBillingTestHarness() {
        Clock mutableClock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }

            @Override
            public Instant instant() {
                return currentInstant.get();
            }
        };
        this.dateCalculator = new BillingDateCalculator(mutableClock);
        this.settingsStore.set(BillingSettings.defaults(currentInstant.get()));

        BillingSettingsRepository settingsRepo = settingsRepository();
        BillingProfileRepository profileRepo = profileRepository();
        BillingChargeRepository chargeRepo = chargeRepository();
        BillingNotificationRepository notificationRepo = notificationRepository();
        PaymentWebhookEventRepository webhookRepo = webhookRepository();
        TenantLookupPort tenantLookup = id -> Optional.ofNullable(tenants.get(id));
        BillingEmailSender emailSender = emailSender();
        PaymentGatewayRegistry registry = new PaymentGatewayRegistry(
                List.of(stubClient(), stubFactusClient()),
                List.of(stubVerifier(), stubFactusVerifier()),
                List.of(stubFactusQueryClient()));
        PlatformPaymentCredentialsPort credsPort = new PlatformPaymentCredentialsPort() {
            @Override
            public PaymentGatewayCredentials getCredentials(PaymentProvider provider) {
                return new PaymentGatewayCredentials(
                        provider, "https://sandbox.test", "https://pay.test", "prv_test", "events_test");
            }

            @Override
            public Integer defaultExpirationSeconds(PaymentProvider provider) {
                return provider == PaymentProvider.FACTUS_PAY ? 86400 : null;
            }
        };

        this.settingsService = new BillingSettingsService(settingsRepo, dateCalculator);
        this.profileService = new BillingProfileService(profileRepo, chargeRepo, tenantLookup, dateCalculator);
        this.notificationService = new BillingNotificationService(
                notificationRepo, chargeRepo, profileRepo, new BillingEmailTemplateRenderer(),
                emailSender, dateCalculator);
        this.developmentBillingService = new DevelopmentBillingService(
                profileRepo, chargeRepo, settingsService, registry, credsPort, notificationService, dateCalculator);
        this.subscriptionBillingService = new SubscriptionBillingService(
                profileRepo, chargeRepo, profileService, registry, credsPort, notificationService, dateCalculator);
        this.chargeManagementService = new ChargeManagementService(
                chargeRepo, profileRepo, notificationRepo, webhookRepo, settingsService,
                notificationService, dateCalculator);
        this.webhookService = new BillingWebhookService(
                registry, credsPort, webhookRepo, chargeRepo, profileRepo, settingsService,
                notificationService, dateCalculator);
        this.publicPaymentService = new BillingPublicPaymentService(
                chargeRepo, profileRepo, registry, credsPort, webhookService, dateCalculator);
        this.factusPayCollectionReconciler = new FactusPayCollectionReconciler(
                chargeRepo, registry, credsPort, webhookService);
        this.schedulerService = new BillingSchedulerService(
                settingsService, profileRepo, chargeRepo, subscriptionBillingService,
                notificationService, dateCalculator, factusPayCollectionReconciler);
    }

    void setBogotaDate(int year, int month, int day) {
        currentInstant.set(LocalDate.of(year, month, day).atTime(8, 0).atZone(BOGOTA).toInstant());
    }

    void registerTenant(String tenantId, String name, String planId) {
        tenants.put(tenantId, new TenantSummary(tenantId, name, planId, true));
    }

    private BillingSettingsRepository settingsRepository() {
        return new BillingSettingsRepository() {
            @Override
            public Optional<BillingSettings> findSingleton() {
                return Optional.ofNullable(settingsStore.get());
            }

            @Override
            public BillingSettings save(BillingSettings settings) {
                settingsStore.set(settings);
                return settings;
            }
        };
    }

    private BillingProfileRepository profileRepository() {
        return new BillingProfileRepository() {
            @Override
            public Optional<BillingProfile> findByTenantId(String tenantId) {
                return Optional.ofNullable(profilesByTenant.get(tenantId));
            }

            @Override
            public List<BillingProfile> findByCustomerDocumentNumber(String customerDocumentNumber) {
                return profilesByTenant.values().stream()
                        .filter(p -> customerDocumentNumber.equals(p.getCustomerDocumentNumber()))
                        .toList();
            }

            @Override
            public List<BillingProfile> findAll() {
                return List.copyOf(profilesByTenant.values());
            }

            @Override
            public List<BillingProfile> findActiveDueForEmission(LocalDate maxNextDueDate) {
                return profilesByTenant.values().stream()
                        .filter(p -> p.getSubscriptionStatus() == SubscriptionStatus.ACTIVE
                                && p.getNextDueDate() != null
                                && !p.getNextDueDate().isAfter(maxNextDueDate))
                        .toList();
            }

            @Override
            public BillingProfile save(BillingProfile profile) {
                profilesByTenant.put(profile.getTenantId(), profile);
                return profile;
            }
        };
    }

    private BillingChargeRepository chargeRepository() {
        return new BillingChargeRepository() {
            @Override
            public Optional<BillingCharge> findById(UUID chargeId) {
                return Optional.ofNullable(chargesById.get(chargeId));
            }

            @Override
            public Optional<BillingCharge> findByProviderPaymentLinkId(PaymentProvider provider, String linkId) {
                return chargesById.values().stream()
                        .filter(c -> c.getPaymentProvider() == provider && linkId.equals(c.getProviderPaymentLinkId()))
                        .findFirst();
            }

            @Override
            public Optional<BillingCharge> findByReference(String reference) {
                return chargesById.values().stream()
                        .filter(c -> reference.equals(c.getReference()))
                        .findFirst();
            }

            @Override
            public boolean existsActiveOrPaidDevelopmentCharge(String tenantId, ChargeType chargeType) {
                return chargesById.values().stream()
                        .anyMatch(c -> c.getTenantId().equals(tenantId)
                                && c.getChargeType() == chargeType
                                && c.getStatus() != ChargeStatus.CANCELLED);
            }

            @Override
            public boolean existsActiveOrPaidMonthlyCharge(String tenantId, String billingPeriod) {
                return chargesById.values().stream()
                        .anyMatch(c -> c.getTenantId().equals(tenantId)
                                && c.getChargeType() == ChargeType.MONTHLY
                                && billingPeriod.equals(c.getBillingPeriod())
                                && c.getStatus() != ChargeStatus.CANCELLED);
            }

            @Override
            public List<BillingCharge> findByTenantId(String tenantId) {
                return chargesById.values().stream()
                        .filter(c -> c.getTenantId().equals(tenantId))
                        .sorted(Comparator.comparing(BillingCharge::getCreatedAt).reversed())
                        .toList();
            }

            @Override
            public List<BillingCharge> findByFilters(String tenantId, ChargeType chargeType, ChargeStatus status) {
                return chargesById.values().stream()
                        .filter(c -> tenantId == null || c.getTenantId().equals(tenantId))
                        .filter(c -> chargeType == null || c.getChargeType() == chargeType)
                        .filter(c -> status == null || c.getStatus() == status)
                        .sorted(Comparator.comparing(BillingCharge::getCreatedAt).reversed())
                        .toList();
            }

            @Override
            public List<BillingCharge> findPendingDueOn(LocalDate dueDate) {
                return chargesById.values().stream()
                        .filter(c -> c.getStatus() == ChargeStatus.PENDING && dueDate.equals(c.getDueDate()))
                        .toList();
            }

            @Override
            public List<BillingCharge> findPendingDueOnOrBefore(LocalDate cutoffDueDate) {
                return chargesById.values().stream()
                        .filter(c -> c.getStatus() == ChargeStatus.PENDING && !c.getDueDate().isAfter(cutoffDueDate))
                        .toList();
            }

            @Override
            public List<BillingCharge> findPaid(String tenantId, Instant from, Instant to) {
                return chargesById.values().stream()
                        .filter(c -> c.getStatus() == ChargeStatus.PAID)
                        .filter(c -> tenantId == null || c.getTenantId().equals(tenantId))
                        .filter(c -> from == null || !c.getPaidAt().isBefore(from))
                        .filter(c -> to == null || !c.getPaidAt().isAfter(to))
                        .sorted(Comparator.comparing(BillingCharge::getPaidAt).reversed())
                        .toList();
            }

            @Override
            public List<BillingCharge> findPayableByProvider(PaymentProvider provider) {
                return chargesById.values().stream()
                        .filter(c -> c.getPaymentProvider() == provider
                                && (c.getStatus() == ChargeStatus.PENDING || c.getStatus() == ChargeStatus.OVERDUE))
                        .toList();
            }

            @Override
            public List<BillingCharge> findPayableByTenantIds(List<String> tenantIds) {
                return chargesById.values().stream()
                        .filter(c -> tenantIds.contains(c.getTenantId())
                                && (c.getStatus() == ChargeStatus.PENDING || c.getStatus() == ChargeStatus.OVERDUE))
                        .sorted(Comparator.comparing(BillingCharge::getDueDate))
                        .toList();
            }

            @Override
            public BillingCharge save(BillingCharge charge) {
                chargesById.put(charge.getId(), charge);
                return charge;
            }
        };
    }

    private BillingNotificationRepository notificationRepository() {
        return new BillingNotificationRepository() {
            @Override
            public Optional<BillingNotification> findByIdempotencyKey(String idempotencyKey) {
                return notificationsById.values().stream()
                        .filter(n -> idempotencyKey.equals(n.getIdempotencyKey()))
                        .findFirst();
            }

            @Override
            public List<BillingNotification> findByChargeId(UUID chargeId) {
                return notificationsById.values().stream()
                        .filter(n -> chargeId.equals(n.getChargeId()))
                        .toList();
            }

            @Override
            public List<BillingNotification> findRetryableFailed(int maxRetries) {
                return notificationsById.values().stream()
                        .filter(n -> n.getStatus() == NotificationStatus.FAILED && n.getAttempts() < maxRetries)
                        .toList();
            }

            @Override
            public BillingNotification save(BillingNotification notification) {
                notificationsById.put(notification.getId(), notification);
                return notification;
            }
        };
    }

    private PaymentWebhookEventRepository webhookRepository() {
        return new PaymentWebhookEventRepository() {
            @Override
            public Optional<PaymentWebhookEvent> findByProviderAndEventKey(PaymentProvider provider, String key) {
                return Optional.ofNullable(eventsByKey.get(provider.name() + ":" + key));
            }

            @Override
            public List<PaymentWebhookEvent> findByChargeId(UUID chargeId) {
                return eventsByKey.values().stream()
                        .filter(e -> chargeId.equals(e.getChargeId()))
                        .toList();
            }

            @Override
            public PaymentWebhookEvent save(PaymentWebhookEvent event) {
                eventsByKey.put(event.getPaymentProvider().name() + ":" + event.getProviderEventKey(), event);
                return event;
            }
        };
    }

    private BillingEmailSender emailSender() {
        return message -> {
            if (failEmailDelivery.get()) {
                throw new EmailDeliveryException("Simulated Resend 503");
            }
            sentEmails.add(message);
            return new EmailSendResult("re_msg_" + sentEmails.size());
        };
    }

    private PaymentGatewayClient stubClient() {
        return new PaymentGatewayClient() {
            @Override
            public PaymentProvider provider() {
                return PaymentProvider.WOMPI;
            }

            @Override
            public PaymentLinkResult createPaymentLink(
                    PaymentGatewayCredentials credentials,
                    CreatePaymentLinkRequest request) {
                String id = "stub_link_" + linkSeq.getAndIncrement();
                return new PaymentLinkResult(PaymentProvider.WOMPI, id, credentials.checkoutBaseUrl() + "/" + id);
            }
        };
    }

    private PaymentWebhookVerifier stubVerifier() {
        return new PaymentWebhookVerifier() {
            @Override
            public PaymentProvider provider() {
                return PaymentProvider.WOMPI;
            }

            @Override
            public NormalizedPaymentEvent verifyAndParse(
                    PaymentGatewayCredentials credentials,
                    Map<String, String> headers,
                    String rawBody) {
                if (rejectNextWebhookSignature.getAndSet(false)) {
                    throw new InvalidWebhookSignatureException("Invalid signature");
                }
                return nextParsedWebhook.get();
            }
        };
    }

    private PaymentGatewayClient stubFactusClient() {
        return new PaymentGatewayClient() {
            @Override
            public PaymentProvider provider() {
                return PaymentProvider.FACTUS_PAY;
            }

            @Override
            public PaymentLinkResult createPaymentLink(
                    PaymentGatewayCredentials credentials,
                    CreatePaymentLinkRequest request) {
                int seq = factusCreateCount.incrementAndGet();
                String key = "@BREB_KEY_" + seq;
                String qr = "data:image/png;base64,QR_" + seq;
                Instant expiresAt = currentInstant.get().plusSeconds(
                        request.expirationSeconds() != null ? request.expirationSeconds() : 86400L);
                factusRemoteCollections.put(
                        request.reference(),
                        new PaymentCollectionStatus(
                                PaymentProvider.FACTUS_PAY,
                                request.reference(),
                                NormalizedTransactionStatus.PENDING,
                                request.amountInMinorUnits(),
                                request.currency(),
                                key,
                                qr,
                                expiresAt,
                                null,
                                null,
                                null,
                                null));
                return new PaymentLinkResult(
                        PaymentProvider.FACTUS_PAY,
                        request.reference(),
                        credentials.checkoutBaseUrl() + "/" + request.reference(),
                        key,
                        qr,
                        expiresAt);
            }
        };
    }

    private PaymentCollectionQueryClient stubFactusQueryClient() {
        return new PaymentCollectionQueryClient() {
            @Override
            public PaymentProvider provider() {
                return PaymentProvider.FACTUS_PAY;
            }

            @Override
            public PaymentCollectionStatus getCollection(PaymentGatewayCredentials credentials, String reference) {
                PaymentCollectionStatus status = factusRemoteCollections.get(reference);
                if (status == null) {
                    throw new com.rafaga.backend.payments.spi.exception.PaymentGatewayException("Not found");
                }
                return status;
            }
        };
    }

    private PaymentWebhookVerifier stubFactusVerifier() {
        return new PaymentWebhookVerifier() {
            @Override
            public PaymentProvider provider() {
                return PaymentProvider.FACTUS_PAY;
            }

            @Override
            public NormalizedPaymentEvent verifyAndParse(
                    PaymentGatewayCredentials credentials,
                    Map<String, String> headers,
                    String rawBody) {
                return verifyAndParse(credentials, headers, Map.of(), rawBody);
            }

            @Override
            public NormalizedPaymentEvent verifyAndParse(
                    PaymentGatewayCredentials credentials,
                    Map<String, String> headers,
                    Map<String, String> queryParams,
                    String rawBody) {
                if (rejectNextWebhookSignature.getAndSet(false)) {
                    throw new InvalidWebhookSignatureException("Invalid FactusPay key");
                }
                return nextParsedWebhook.get();
            }
        };
    }
}
