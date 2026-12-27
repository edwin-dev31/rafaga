package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.command.ActivateSubscriptionCommand;
import com.rafaga.backend.billing.application.dto.BillingProfileDetailDto;
import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.service.automation.BillingNotificationService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.vo.SubscriptionActivation;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SubscriptionBillingService {

    private static final String SYSTEM_ACTOR = "system:scheduler";
    private static final int MAX_CATCHUP_CYCLES = 12;

    private final BillingProfileRepository profileRepository;
    private final BillingChargeRepository chargeRepository;
    private final BillingProfileService profileService;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final PlatformPaymentCredentialsPort credentialsPort;
    private final BillingNotificationService notificationService;
    private final BillingDateCalculator dateCalculator;

    @Transactional
    public BillingProfileDetailDto activate(
            String tenantId,
            ActivateSubscriptionCommand command,
            String actor) {
        BillingProfile profile = requireProfile(tenantId);
        SubscriptionActivation activation = SubscriptionActivation.builder()
                .monthlyAmountCop(command.monthlyAmountCop())
                .firstBillingDate(command.firstBillingDate())
                .billingDayOfMonth(command.billingDayOfMonth())
                .build();

        profile.activateSubscription(activation, actor, dateCalculator.now());
        BillingProfile saved = profileRepository.save(profile);
        return profileService.buildDetailDto(saved);
    }

    @Transactional
    public BillingProfileDetailDto deactivate(String tenantId, String actor) {
        BillingProfile profile = requireProfile(tenantId);
        profile.deactivateSubscription(actor, dateCalculator.now());
        BillingProfile saved = profileRepository.save(profile);
        return profileService.buildDetailDto(saved);
    }

    /**
     * Emits all monthly charges whose emission window ({@code dueDate - reminderDaysBefore <= today})
     * has arrived, freezing the profile's current {@code monthlyAmountCop} and advancing {@code nextDueDate}.
     */
    @Transactional
    public int issueMonthlyChargesIfDue(BillingProfile profile, BillingSettings settings, LocalDate today) {
        int issuedCount = 0;
        int guard = 0;

        while (isDueForEmission(profile, settings, today) && guard < MAX_CATCHUP_CYCLES) {
            guard++;
            LocalDate dueDate = profile.getNextDueDate();
            String period = dateCalculator.billingPeriod(dueDate);

            if (!chargeRepository.existsActiveOrPaidMonthlyCharge(profile.getTenantId(), period)) {
                issueSingleMonthlyCharge(profile, settings, today, dueDate, period);
                issuedCount++;
            }

            LocalDate followingDueDate = dateCalculator.nextMonthlyDueDate(dueDate, profile.getBillingDayOfMonth());
            profile.advanceNextDueDate(followingDueDate, dateCalculator.now());
            profileRepository.save(profile);
        }
        return issuedCount;
    }

    private void issueSingleMonthlyCharge(
            BillingProfile profile,
            BillingSettings settings,
            LocalDate issueDate,
            LocalDate dueDate,
            String period) {
        UUID chargeId = UUID.randomUUID();
        long frozenAmountCop = profile.getMonthlyAmountCop();
        String concept = "Suscripción mensual Ráfaga " + period + " - " + profile.getTenantNameSnapshot();
        String reference = buildMonthlyReference(period, chargeId);
        PaymentProvider provider = settings.getDefaultPaymentProvider();
        PaymentLinkResult link = provider == PaymentProvider.MANUAL
                ? null
                : createPaymentLink(provider, concept, frozenAmountCop, reference);

        Instant now = dateCalculator.now();
        BillingCharge charge = BillingCharge.builder()
                .id(chargeId)
                .tenantId(profile.getTenantId())
                .billingProfileId(profile.getId())
                .chargeType(ChargeType.MONTHLY)
                .status(ChargeStatus.PENDING)
                .billingPeriod(period)
                .concept(concept)
                .amountCop(frozenAmountCop)
                .currency(BillingCharge.CURRENCY_COP)
                .issueDate(issueDate)
                .dueDate(dueDate)
                .reference(reference)
                .paymentProvider(link != null ? link.provider() : PaymentProvider.MANUAL)
                .providerPaymentLinkId(link != null ? link.providerPaymentLinkId() : null)
                .providerPaymentUrl(link != null ? link.paymentUrl() : null)
                .createdAt(now)
                .createdBy(SYSTEM_ACTOR)
                .updatedAt(now)
                .build();

        BillingCharge saved = chargeRepository.save(charge);
        if (provider != PaymentProvider.MANUAL) {
            sendMonthlyRequestEmail(saved, profile, settings);
        }
    }

    private void sendMonthlyRequestEmail(
            BillingCharge charge,
            BillingProfile profile,
            BillingSettings settings) {
        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(NotificationType.MONTHLY_CHARGE_REQUEST)
                .senderEmail(settings.getSenderEmail())
                .recipients(List.of(profile.getBillingEmail()))
                .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                        charge.getId(), NotificationType.MONTHLY_CHARGE_REQUEST, charge.getIssueDate()))
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantNameSnapshot())
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .dueDate(charge.getDueDate())
                .paymentUrl(charge.getProviderPaymentUrl())
                .reference(charge.getReference())
                .build();
        notificationService.sendIdempotent(input, charge.getId());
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
                    "Failed to create monthly payment link with " + provider + ": " + ex.getMessage(),
                    ex);
        }
    }

    private boolean isDueForEmission(BillingProfile profile, BillingSettings settings, LocalDate today) {
        if (profile.getSubscriptionStatus() != SubscriptionStatus.ACTIVE || profile.getNextDueDate() == null) {
            return false;
        }
        LocalDate emissionDate = dateCalculator.monthlyIssueDate(
                profile.getNextDueDate(), settings.getMonthlyReminderDaysBefore());
        return !today.isBefore(emissionDate);
    }

    private BillingProfile requireProfile(String tenantId) {
        return profileRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PROFILE_NOT_FOUND,
                        "Billing profile not found for tenant: " + tenantId));
    }

    private static String buildMonthlyReference(String period, UUID chargeId) {
        String compactPeriod = period.replace("-", "");
        String shortId = chargeId.toString().substring(0, 8);
        return "RFG-M-" + compactPeriod + "-" + shortId;
    }
}
