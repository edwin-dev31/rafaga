package com.rafaga.backend.billing.application.service.automation;

import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.port.out.repository.PaymentWebhookEventRepository;
import com.rafaga.backend.billing.application.service.BillingSettingsService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.PaymentWebhookEvent;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.InvalidWebhookSignatureException;
import com.rafaga.backend.payments.spi.exception.UnsupportedPaymentProviderException;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BillingWebhookService {

    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final PlatformPaymentCredentialsPort credentialsPort;
    private final PaymentWebhookEventRepository webhookEventRepository;
    private final BillingChargeRepository chargeRepository;
    private final BillingProfileRepository profileRepository;
    private final BillingSettingsService settingsService;
    private final BillingNotificationService notificationService;
    private final BillingDateCalculator dateCalculator;

    @Transactional
    public WebhookProcessingResult processWebhook(
            String providerCode,
            Map<String, String> headers,
            String rawBody) {
        return processWebhook(providerCode, headers, Map.of(), rawBody);
    }

    @Transactional
    public WebhookProcessingResult processWebhook(
            String providerCode,
            Map<String, String> headers,
            Map<String, String> queryParams,
            String rawBody) {
        PaymentProvider provider = resolveProvider(providerCode);
        NormalizedPaymentEvent event = verifyAndParse(provider, headers, queryParams, rawBody);

        if (webhookEventRepository.findByProviderAndEventKey(provider, event.providerEventKey()).isPresent()) {
            return WebhookProcessingResult.DUPLICATE;
        }

        if (event.status() != NormalizedTransactionStatus.APPROVED) {
            recordEvent(event, null, WebhookProcessingResult.IGNORED, null);
            return WebhookProcessingResult.IGNORED;
        }

        return reconcileApprovedEvent(event);
    }

    @Transactional
    public boolean reconcileRemotePaidCollection(BillingCharge charge, PaymentCollectionStatus remoteStatus) {
        if (remoteStatus == null || remoteStatus.status() != NormalizedTransactionStatus.APPROVED) {
            return false;
        }
        if (charge.getStatus() != ChargeStatus.PENDING && charge.getStatus() != ChargeStatus.OVERDUE) {
            return false;
        }
        if (!BillingCharge.CURRENCY_COP.equalsIgnoreCase(remoteStatus.currency())
                || remoteStatus.amountInMinorUnits() != charge.amountInMinorUnits()) {
            return false;
        }

        Instant paidAt = remoteStatus.collectedAt() != null ? remoteStatus.collectedAt() : dateCalculator.now();
        String txId = charge.getPaymentProvider().name().toLowerCase() + ":" + charge.getReference();
        String method = charge.getPaymentProvider() == PaymentProvider.FACTUS_PAY ? "BRE_B" : null;
        charge.markPaid(txId, method, paidAt);
        chargeRepository.save(charge);
        sendPaymentConfirmation(charge);
        return true;
    }

    private WebhookProcessingResult reconcileApprovedEvent(NormalizedPaymentEvent event) {
        Optional<BillingCharge> chargeOpt = locateCharge(event);
        if (chargeOpt.isEmpty()) {
            return recordDiscrepancy(event, null, "No BillingCharge found for link/reference");
        }

        BillingCharge charge = chargeOpt.get();
        String discrepancy = validateReconciliation(event, charge);
        if (discrepancy != null) {
            return recordDiscrepancy(event, charge, discrepancy);
        }

        Instant now = dateCalculator.now();
        charge.markPaid(event.providerTransactionId(), event.paymentMethodType(), now);
        chargeRepository.save(charge);
        recordEvent(event, charge.getId(), WebhookProcessingResult.PROCESSED, null);
        sendPaymentConfirmation(charge);
        return WebhookProcessingResult.PROCESSED;
    }

    private String validateReconciliation(NormalizedPaymentEvent event, BillingCharge charge) {
        if (!BillingCharge.CURRENCY_COP.equalsIgnoreCase(event.currency())) {
            return "Currency mismatch: expected COP but received " + event.currency();
        }
        if (event.amountInMinorUnits() != charge.amountInMinorUnits()) {
            return "Amount mismatch: expected " + charge.amountInMinorUnits()
                    + " minor units but received " + event.amountInMinorUnits();
        }
        if (charge.getStatus() != ChargeStatus.PENDING && charge.getStatus() != ChargeStatus.OVERDUE) {
            return "Charge is not payable (current status: " + charge.getStatus() + ")";
        }
        return null;
    }

    private WebhookProcessingResult recordDiscrepancy(
            NormalizedPaymentEvent event,
            BillingCharge charge,
            String reason) {
        recordEvent(event, charge != null ? charge.getId() : null, WebhookProcessingResult.DISCREPANCY, reason);
        sendDiscrepancyAlert(event, charge, reason);
        return WebhookProcessingResult.DISCREPANCY;
    }

    private void sendPaymentConfirmation(BillingCharge charge) {
        BillingSettings settings = settingsService.loadSettings();
        profileRepository.findByTenantId(charge.getTenantId()).ifPresent(profile -> {
            EmailTemplateInput input = EmailTemplateInput.builder()
                    .notificationType(NotificationType.PAYMENT_CONFIRMATION)
                    .senderEmail(settings.getSenderEmail())
                    .recipients(List.of(profile.getBillingEmail()))
                    .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                            charge.getId(), NotificationType.PAYMENT_CONFIRMATION, charge.getProviderTransactionId()))
                    .tenantId(profile.getTenantId())
                    .tenantName(profile.getTenantNameSnapshot())
                    .concept(charge.getConcept())
                    .amountCop(charge.getAmountCop())
                    .dueDate(charge.getDueDate())
                    .reference(charge.getReference())
                    .build();
            notificationService.sendIdempotent(input, charge.getId());
        });
    }

    private void sendDiscrepancyAlert(
            NormalizedPaymentEvent event,
            BillingCharge charge,
            String reason) {
        BillingSettings settings = settingsService.loadSettings();
        String tenantId = charge != null ? charge.getTenantId() : "unknown";
        String tenantName = charge != null
                ? profileRepository.findByTenantId(charge.getTenantId())
                        .map(BillingProfile::getTenantNameSnapshot)
                        .orElse(charge.getTenantId())
                : "Desconocido";

        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(NotificationType.PAYMENT_DISCREPANCY_ALERT)
                .senderEmail(settings.getSenderEmail())
                .recipients(settings.getInternalAlertEmails())
                .idempotencyKey("discrepancy:" + event.provider().name() + ":" + event.providerEventKey())
                .tenantId(tenantId)
                .tenantName(tenantName)
                .concept(charge != null ? charge.getConcept() : "Transacción sin cobro asociado")
                .amountCop(event.amountInMinorUnits() / 100L)
                .dueDate(charge != null ? charge.getDueDate() : null)
                .reference(event.reference() != null ? event.reference() : event.providerTransactionId())
                .detailNote(reason)
                .build();
        notificationService.sendIdempotent(input, charge != null ? charge.getId() : null);
    }

    private Optional<BillingCharge> locateCharge(NormalizedPaymentEvent event) {
        if (event.providerPaymentLinkId() != null && !event.providerPaymentLinkId().isBlank()) {
            Optional<BillingCharge> byLink = chargeRepository.findByProviderPaymentLinkId(
                    event.provider(), event.providerPaymentLinkId());
            if (byLink.isPresent()) {
                return byLink;
            }
        }
        if (event.reference() != null && !event.reference().isBlank()) {
            return chargeRepository.findByReference(event.reference());
        }
        return Optional.empty();
    }

    private void recordEvent(
            NormalizedPaymentEvent event,
            UUID chargeId,
            WebhookProcessingResult result,
            String discrepancyReason) {
        Instant now = dateCalculator.now();
        PaymentWebhookEvent audit = PaymentWebhookEvent.builder()
                .id(UUID.randomUUID())
                .paymentProvider(event.provider())
                .providerEventKey(event.providerEventKey())
                .eventType(event.eventType())
                .providerTransactionId(event.providerTransactionId())
                .providerPaymentLinkId(event.providerPaymentLinkId())
                .transactionStatus(event.status().name())
                .amountInMinorUnits(event.amountInMinorUnits())
                .currency(event.currency())
                .chargeId(chargeId)
                .processingResult(result)
                .discrepancyReason(discrepancyReason)
                .rawPayload(event.rawPayload())
                .receivedAt(now)
                .processedAt(now)
                .build();
        webhookEventRepository.save(audit);
    }

    private PaymentProvider resolveProvider(String providerCode) {
        return PaymentProvider.fromCode(providerCode)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PAYMENT_PROVIDER_UNSUPPORTED,
                        "Unsupported payment provider: " + providerCode));
    }

    private NormalizedPaymentEvent verifyAndParse(
            PaymentProvider provider,
            Map<String, String> headers,
            Map<String, String> queryParams,
            String rawBody) {
        try {
            PaymentGatewayCredentials credentials = credentialsPort.getCredentials(provider);
            return paymentGatewayRegistry.getWebhookVerifier(provider)
                    .verifyAndParse(credentials, headers, queryParams, rawBody);
        } catch (UnsupportedPaymentProviderException ex) {
            throw new BillingException(
                    BillingErrorCode.BILLING_PAYMENT_PROVIDER_UNSUPPORTED,
                    ex.getMessage(),
                    ex);
        } catch (InvalidWebhookSignatureException ex) {
            throw new BillingException(
                    BillingErrorCode.BILLING_WEBHOOK_INVALID_SIGNATURE,
                    ex.getMessage(),
                    ex);
        }
    }
}
