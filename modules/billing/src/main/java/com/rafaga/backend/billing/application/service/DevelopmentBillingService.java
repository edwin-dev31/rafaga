package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.command.RequestDevelopmentChargeCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.service.automation.BillingNotificationService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingNotification;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class DevelopmentBillingService {

    private static final DateTimeFormatter COMPACT_DATE = DateTimeFormatter.BASIC_ISO_DATE;

    private final BillingProfileRepository profileRepository;
    private final BillingChargeRepository chargeRepository;
    private final BillingSettingsService settingsService;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final PlatformPaymentCredentialsPort credentialsPort;
    private final BillingNotificationService notificationService;
    private final BillingDateCalculator dateCalculator;

    @Transactional
    public BillingChargeDto requestFirstInstallment(
            String tenantId,
            RequestDevelopmentChargeCommand command,
            String actor) {
        return requestDevelopmentCharge(tenantId, ChargeType.DEVELOPMENT_FIRST, command, actor);
    }

    @Transactional
    public BillingChargeDto requestSecondInstallment(
            String tenantId,
            RequestDevelopmentChargeCommand command,
            String actor) {
        return requestDevelopmentCharge(tenantId, ChargeType.DEVELOPMENT_SECOND, command, actor);
    }

    private BillingChargeDto requestDevelopmentCharge(
            String tenantId,
            ChargeType chargeType,
            RequestDevelopmentChargeCommand command,
            String actor) {
        BillingProfile profile = profileRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PROFILE_NOT_FOUND,
                        "Billing profile not found for tenant: " + tenantId));

        if (chargeRepository.existsActiveOrPaidDevelopmentCharge(tenantId, chargeType)) {
            throw new BillingException(
                    BillingErrorCode.BILLING_DEVELOPMENT_CHARGE_ALREADY_EXISTS,
                    "An active or paid " + chargeType + " charge already exists for tenant: " + tenantId);
        }

        BillingSettings settings = settingsService.loadSettings();
        LocalDate issueDate = dateCalculator.today(settings.getTimezone());
        long amountCop = resolveAmount(profile, chargeType, command);
        LocalDate dueDate = resolveDueDate(settings, chargeType, issueDate, command);
        String concept = buildConcept(profile.getTenantNameSnapshot(), chargeType);

        UUID chargeId = UUID.randomUUID();
        String reference = buildReference(chargeType, issueDate, chargeId);
        PaymentProvider provider = settings.getDefaultPaymentProvider();
        PaymentLinkResult link = provider == PaymentProvider.MANUAL
                ? null
                : createPaymentLink(provider, concept, amountCop, reference);

        Instant now = dateCalculator.now();
        BillingCharge charge = BillingCharge.builder()
                .id(chargeId)
                .tenantId(profile.getTenantId())
                .billingProfileId(profile.getId())
                .chargeType(chargeType)
                .status(ChargeStatus.PENDING)
                .concept(concept)
                .amountCop(amountCop)
                .currency(BillingCharge.CURRENCY_COP)
                .issueDate(issueDate)
                .dueDate(dueDate)
                .reference(reference)
                .paymentProvider(link != null ? link.provider() : PaymentProvider.MANUAL)
                .providerPaymentLinkId(link != null ? link.providerPaymentLinkId() : null)
                .providerPaymentUrl(link != null ? link.paymentUrl() : null)
                .createdAt(now)
                .createdBy(actor)
                .updatedAt(now)
                .build();

        BillingCharge saved = chargeRepository.save(charge);
        if (provider == PaymentProvider.MANUAL) {
            return BillingChargeDto.from(saved, false);
        }
        NotificationType notificationType = chargeType == ChargeType.DEVELOPMENT_FIRST
                ? NotificationType.DEVELOPMENT_FIRST_REQUEST
                : NotificationType.DEVELOPMENT_SECOND_REQUEST;

        BillingNotification notification = sendChargeRequestEmail(saved, profile, settings, notificationType);
        return BillingChargeDto.from(saved, notification.getStatus() == NotificationStatus.SENT);
    }

    private PaymentLinkResult createPaymentLink(
            PaymentProvider provider,
            String concept,
            long amountCop,
            String reference) {
        try {
            PaymentGatewayCredentials credentials = credentialsPort.getCredentials(provider);
            CreatePaymentLinkRequest request = new CreatePaymentLinkRequest(
                    concept,
                    concept,
                    Math.multiplyExact(amountCop, 100L),
                    BillingCharge.CURRENCY_COP,
                    reference,
                    true,
                    false);
            return paymentGatewayRegistry.getClient(provider).createPaymentLink(credentials, request);
        } catch (PaymentGatewayException ex) {
            throw new BillingException(
                    BillingErrorCode.BILLING_PAYMENT_PROVIDER_ERROR,
                    "Failed to create payment link with " + provider + ": " + ex.getMessage(),
                    ex);
        }
    }

    private BillingNotification sendChargeRequestEmail(
            BillingCharge charge,
            BillingProfile profile,
            BillingSettings settings,
            NotificationType type) {
        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(type)
                .senderEmail(settings.getSenderEmail())
                .recipients(List.of(profile.getBillingEmail()))
                .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                        charge.getId(), type, charge.getIssueDate()))
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantNameSnapshot())
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .dueDate(charge.getDueDate())
                .paymentUrl(charge.getProviderPaymentUrl())
                .reference(charge.getReference())
                .build();
        return notificationService.sendIdempotent(input, charge.getId());
    }

    private static long resolveAmount(
            BillingProfile profile,
            ChargeType chargeType,
            RequestDevelopmentChargeCommand command) {
        long amount = (command != null && command.amountCop() != null)
                ? command.amountCop()
                : (chargeType == ChargeType.DEVELOPMENT_FIRST
                        ? profile.getDevelopmentFirstCop()
                        : profile.getDevelopmentSecondCop());
        if (amount <= 0) {
            throw new BillingException(
                    BillingErrorCode.BILLING_DEVELOPMENT_SPLIT_INVALID,
                    "Development charge amount must be positive in COP");
        }
        return amount;
    }

    private LocalDate resolveDueDate(
            BillingSettings settings,
            ChargeType chargeType,
            LocalDate issueDate,
            RequestDevelopmentChargeCommand command) {
        if (command != null && command.dueDate() != null) {
            return command.dueDate();
        }
        int defaultDays = chargeType == ChargeType.DEVELOPMENT_FIRST
                ? settings.getDefaultDevFirstDueDays()
                : settings.getDefaultDevSecondDueDays();
        return dateCalculator.developmentDueDate(issueDate, defaultDays);
    }

    private static String buildConcept(String tenantName, ChargeType chargeType) {
        String prefix = chargeType == ChargeType.DEVELOPMENT_FIRST
                ? "Primer pago desarrollo inicial"
                : "Segundo pago desarrollo inicial";
        return prefix + " - " + tenantName;
    }

    private static String buildReference(ChargeType chargeType, LocalDate issueDate, UUID chargeId) {
        String code = chargeType == ChargeType.DEVELOPMENT_FIRST ? "D1" : "D2";
        String shortId = chargeId.toString().substring(0, 8);
        return "RFG-" + code + "-" + issueDate.format(COMPACT_DATE) + "-" + shortId;
    }
}
