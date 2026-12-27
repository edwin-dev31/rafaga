package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.command.ChargeFilterCommand;
import com.rafaga.backend.billing.application.command.PaymentHistoryFilterCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDetailDto;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.BillingNotificationDto;
import com.rafaga.backend.billing.application.dto.PaymentWebhookEventDto;
import com.rafaga.backend.billing.application.dto.result.NotificationResendResultDto;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingNotificationRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.port.out.repository.PaymentWebhookEventRepository;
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
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChargeManagementService {

    private final BillingChargeRepository chargeRepository;
    private final BillingProfileRepository profileRepository;
    private final BillingNotificationRepository notificationRepository;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final BillingSettingsService settingsService;
    private final BillingNotificationService notificationService;
    private final BillingDateCalculator dateCalculator;

    @Transactional(readOnly = true)
    public List<BillingChargeDto> listCharges(ChargeFilterCommand filter) {
        String tenantId = filter != null ? filter.tenantId() : null;
        return chargeRepository.findByFilters(
                        tenantId,
                        filter != null ? filter.type() : null,
                        filter != null ? filter.status() : null)
                .stream()
                .map(c -> BillingChargeDto.from(c, null))
                .toList();
    }

    @Transactional(readOnly = true)
    public BillingChargeDetailDto getChargeDetail(UUID chargeId) {
        BillingCharge charge = requireCharge(chargeId);
        String tenantName = profileRepository.findByTenantId(charge.getTenantId())
                .map(BillingProfile::getTenantNameSnapshot)
                .orElse(charge.getTenantId());
        List<BillingNotificationDto> notifications = notificationRepository.findByChargeId(chargeId).stream()
                .map(BillingNotificationDto::from)
                .toList();
        List<PaymentWebhookEventDto> events = webhookEventRepository.findByChargeId(chargeId).stream()
                .map(PaymentWebhookEventDto::from)
                .toList();
        return BillingChargeDetailDto.from(charge, tenantName, notifications, events);
    }

    @Transactional
    public NotificationResendResultDto resendChargeLink(UUID chargeId, String actor) {
        BillingCharge charge = requireCharge(chargeId);
        if (!charge.isResendable()) {
            throw new BillingException(
                    BillingErrorCode.BILLING_CHARGE_NOT_RESENDABLE,
                    "Charge cannot be resent in status: " + charge.getStatus());
        }
        if (charge.getPaymentProvider() == PaymentProvider.MANUAL
                || charge.getProviderPaymentUrl() == null
                || charge.getProviderPaymentUrl().isBlank()) {
            throw new BillingException(
                    BillingErrorCode.BILLING_CHARGE_NOT_RESENDABLE,
                    "Manual charges do not have an online payment link to resend");
        }
        BillingProfile profile = profileRepository.findByTenantId(charge.getTenantId())
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PROFILE_NOT_FOUND,
                        "Billing profile not found for tenant: " + charge.getTenantId()));
        BillingSettings settings = settingsService.loadSettings();

        NotificationType type = resolveRequestNotificationType(charge.getChargeType());
        String resendKey = "resend:" + charge.getId() + ":" + UUID.randomUUID();
        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(type)
                .senderEmail(settings.getSenderEmail())
                .recipients(List.of(profile.getBillingEmail()))
                .idempotencyKey(resendKey)
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantNameSnapshot())
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .dueDate(charge.getDueDate())
                .paymentUrl(charge.getProviderPaymentUrl())
                .reference(charge.getReference())
                .detailNote("Reenviado por " + actor)
                .build();

        BillingNotification notification = notificationService.sendIdempotent(input, charge.getId());
        return new NotificationResendResultDto(
                notification.getId(),
                notification.getStatus().name(),
                notification.getSentAt());
    }

    @Transactional
    public BillingChargeDto cancelCharge(UUID chargeId, String reason, String actor) {
        BillingCharge charge = requireCharge(chargeId);
        String fullReason = (reason == null || reason.isBlank())
                ? "Cancelled by " + actor
                : reason.trim() + " (by " + actor + ")";
        charge.cancel(fullReason, dateCalculator.now());
        BillingCharge saved = chargeRepository.save(charge);
        return BillingChargeDto.from(saved, null);
    }

    @Transactional
    public BillingChargeDto markChargePaid(
            UUID chargeId,
            String paymentMethodType,
            String externalReference,
            boolean sendConfirmationEmail,
            String actor) {
        BillingCharge charge = requireCharge(chargeId);
        if (!charge.getStatus().canTransitionTo(ChargeStatus.PAID)) {
            throw new BillingException(
                    BillingErrorCode.BILLING_CHARGE_NOT_PAYABLE,
                    "Charge cannot be marked PAID from status: " + charge.getStatus());
        }
        String method = (paymentMethodType == null || paymentMethodType.isBlank())
                ? "QR_TRANSFER"
                : paymentMethodType.trim();
        String txId = (externalReference == null || externalReference.isBlank())
                ? "MANUAL-" + charge.getReference()
                : externalReference.trim();

        charge.markPaid(txId, method, dateCalculator.now());
        BillingCharge saved = chargeRepository.save(charge);

        Boolean emailSent = false;
        if (sendConfirmationEmail) {
            BillingSettings settings = settingsService.loadSettings();
            emailSent = profileRepository.findByTenantId(saved.getTenantId())
                    .map(profile -> {
                        EmailTemplateInput input = EmailTemplateInput.builder()
                                .notificationType(NotificationType.PAYMENT_CONFIRMATION)
                                .senderEmail(settings.getSenderEmail())
                                .recipients(List.of(profile.getBillingEmail()))
                                .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                                        saved.getId(), NotificationType.PAYMENT_CONFIRMATION, saved.getProviderTransactionId()))
                                .tenantId(profile.getTenantId())
                                .tenantName(profile.getTenantNameSnapshot())
                                .concept(saved.getConcept())
                                .amountCop(saved.getAmountCop())
                                .dueDate(saved.getDueDate())
                                .reference(saved.getReference())
                                .detailNote("Confirmado manualmente por " + actor)
                                .build();
                        BillingNotification sent = notificationService.sendIdempotent(input, saved.getId());
                        return sent.getStatus() == NotificationStatus.SENT;
                    })
                    .orElse(false);
        }
        return BillingChargeDto.from(saved, emailSent);
    }

    @Transactional(readOnly = true)
    public List<BillingChargeDto> listPayments(PaymentHistoryFilterCommand filter) {
        BillingSettings settings = settingsService.loadSettings();
        ZoneId zone = ZoneId.of(settings.getTimezone());
        Instant from = (filter != null && filter.from() != null)
                ? filter.from().atStartOfDay(zone).toInstant()
                : null;
        Instant to = (filter != null && filter.to() != null)
                ? filter.to().plusDays(1).atStartOfDay(zone).minusNanos(1).toInstant()
                : null;

        return chargeRepository.findPaid(filter != null ? filter.tenantId() : null, from, to).stream()
                .map(c -> BillingChargeDto.from(c, null))
                .toList();
    }

    private BillingCharge requireCharge(UUID chargeId) {
        return chargeRepository.findById(chargeId)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_CHARGE_NOT_FOUND,
                        "Billing charge not found: " + chargeId));
    }

    private static NotificationType resolveRequestNotificationType(ChargeType chargeType) {
        return switch (chargeType) {
            case DEVELOPMENT_FIRST -> NotificationType.DEVELOPMENT_FIRST_REQUEST;
            case DEVELOPMENT_SECOND -> NotificationType.DEVELOPMENT_SECOND_REQUEST;
            case MONTHLY -> NotificationType.MONTHLY_CHARGE_REQUEST;
        };
    }
}
