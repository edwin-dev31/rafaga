package com.rafaga.backend.billing.application.service.automation;

import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailSender;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailTemplatePort;
import com.rafaga.backend.billing.application.port.out.email.EmailSendResult;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingNotificationRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingNotification;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.NotificationStatus;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
@RequiredArgsConstructor
public class BillingNotificationService {

    private final BillingNotificationRepository notificationRepository;
    private final BillingChargeRepository chargeRepository;
    private final BillingProfileRepository profileRepository;
    private final BillingEmailTemplatePort templatePort;
    private final BillingEmailSender emailSender;
    private final BillingDateCalculator dateCalculator;

    @Value("${rafaga.billing.resend.max-retries:3}")
    private int maxRetries = 3;

    @Transactional
    public BillingNotification sendIdempotent(EmailTemplateInput input, UUID chargeId) {
        Optional<BillingNotification> existing = notificationRepository.findByIdempotencyKey(input.getIdempotencyKey());
        if (existing.isPresent() && existing.get().getStatus() == NotificationStatus.SENT) {
            return existing.get();
        }

        BillingEmailMessage message = templatePort.render(input);
        Instant now = dateCalculator.now();
        BillingNotification notification = existing.orElseGet(() -> BillingNotification.pending(
                chargeId,
                input.getTenantId(),
                input.getNotificationType(),
                input.getRecipients(),
                message.getSubject(),
                input.getIdempotencyKey(),
                now));

        return attemptDelivery(notification, message);
    }

    @Transactional
    public int retryFailedNotifications(BillingSettings settings) {
        List<BillingNotification> retryable = notificationRepository.findRetryableFailed(maxRetries);
        int retried = 0;
        for (BillingNotification notification : retryable) {
            if (retrySingle(notification, settings)) {
                retried++;
            }
        }
        return retried;
    }

    private boolean retrySingle(BillingNotification notification, BillingSettings settings) {
        if (notification.getChargeId() == null) {
            return false;
        }
        Optional<BillingCharge> chargeOpt = chargeRepository.findById(notification.getChargeId());
        if (chargeOpt.isEmpty()) {
            return false;
        }
        BillingCharge charge = chargeOpt.get();
        String tenantName = profileRepository.findByTenantId(charge.getTenantId())
                .map(BillingProfile::getTenantNameSnapshot)
                .orElse(charge.getTenantId());

        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(notification.getNotificationType())
                .senderEmail(settings.getSenderEmail())
                .recipients(notification.getRecipients())
                .idempotencyKey(notification.getIdempotencyKey())
                .tenantId(charge.getTenantId())
                .tenantName(tenantName)
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .dueDate(charge.getDueDate())
                .paymentUrl(charge.getProviderPaymentUrl())
                .reference(charge.getReference())
                .build();

        BillingEmailMessage message = templatePort.render(input);
        attemptDelivery(notification, message);
        return true;
    }

    private BillingNotification attemptDelivery(BillingNotification notification, BillingEmailMessage message) {
        Instant now = dateCalculator.now();
        try {
            EmailSendResult result = emailSender.send(message);
            notification.markSent(result.providerMessageId(), now);
        } catch (RuntimeException ex) {
            log.warn("Billing email delivery failed for key={}: {}", notification.getIdempotencyKey(), ex.getMessage());
            notification.markFailed(ex.getMessage(), maxRetries, now);
        }
        return notificationRepository.save(notification);
    }

    public static String chargeNotificationKey(UUID chargeId, NotificationType type, Object dateDiscriminator) {
        return "charge:" + chargeId + ":" + type.name() + ":" + dateDiscriminator;
    }
}
