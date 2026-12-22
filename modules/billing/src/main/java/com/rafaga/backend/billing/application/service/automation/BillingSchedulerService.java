package com.rafaga.backend.billing.application.service.automation;

import com.rafaga.backend.billing.application.dto.result.SchedulerRunResultDto;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.service.BillingSettingsService;
import com.rafaga.backend.billing.application.service.SubscriptionBillingService;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import java.time.LocalDate;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BillingSchedulerService {

    private final BillingSettingsService settingsService;
    private final BillingProfileRepository profileRepository;
    private final BillingChargeRepository chargeRepository;
    private final SubscriptionBillingService subscriptionBillingService;
    private final BillingNotificationService notificationService;
    private final BillingDateCalculator dateCalculator;
    private final FactusPayCollectionReconciler factusPayCollectionReconciler;

    public BillingSchedulerService(
            BillingSettingsService settingsService,
            BillingProfileRepository profileRepository,
            BillingChargeRepository chargeRepository,
            SubscriptionBillingService subscriptionBillingService,
            BillingNotificationService notificationService,
            BillingDateCalculator dateCalculator) {
        this(settingsService, profileRepository, chargeRepository, subscriptionBillingService,
                notificationService, dateCalculator, null);
    }

    @Autowired
    public BillingSchedulerService(
            BillingSettingsService settingsService,
            BillingProfileRepository profileRepository,
            BillingChargeRepository chargeRepository,
            SubscriptionBillingService subscriptionBillingService,
            BillingNotificationService notificationService,
            BillingDateCalculator dateCalculator,
            FactusPayCollectionReconciler factusPayCollectionReconciler) {
        this.settingsService = settingsService;
        this.profileRepository = profileRepository;
        this.chargeRepository = chargeRepository;
        this.subscriptionBillingService = subscriptionBillingService;
        this.notificationService = notificationService;
        this.dateCalculator = dateCalculator;
        this.factusPayCollectionReconciler = factusPayCollectionReconciler;
    }

    @Transactional
    @SchedulerLock(name = "billing_daily_scheduler", lockAtMostFor = "PT10M", lockAtLeastFor = "PT30S")
    public SchedulerRunResultDto runDailyCycle() {
        BillingSettings settings = settingsService.loadSettings();
        LocalDate today = dateCalculator.today(settings.getTimezone());

        if (factusPayCollectionReconciler != null) {
            factusPayCollectionReconciler.reconcilePayableFactusPayCharges();
        }
        int monthlyIssued = emitDueMonthlyCharges(settings, today);
        int dueReminders = sendDueDayReminders(settings, today);
        int markedOverdue = markOverdueAndAlertInternally(settings, today);
        int retried = notificationService.retryFailedNotifications(settings);

        return new SchedulerRunResultDto(today, monthlyIssued, dueReminders, markedOverdue, retried);
    }

    private int emitDueMonthlyCharges(BillingSettings settings, LocalDate today) {
        LocalDate maxDueDate = today.plusDays(settings.getMonthlyReminderDaysBefore());
        List<BillingProfile> dueProfiles = profileRepository.findActiveDueForEmission(maxDueDate);
        int issued = 0;
        for (BillingProfile profile : dueProfiles) {
            issued += subscriptionBillingService.issueMonthlyChargesIfDue(profile, settings, today);
        }
        return issued;
    }

    private int sendDueDayReminders(BillingSettings settings, LocalDate today) {
        if (!settings.isMonthlySendDueDayReminder()) {
            return 0;
        }
        List<BillingCharge> dueToday = chargeRepository.findPendingDueOn(today);
        int sent = 0;
        for (BillingCharge charge : dueToday) {
            if (sendClientDueReminder(charge, settings, today)) {
                sent++;
            }
        }
        return sent;
    }

    private boolean sendClientDueReminder(BillingCharge charge, BillingSettings settings, LocalDate today) {
        return profileRepository.findByTenantId(charge.getTenantId()).map(profile -> {
            EmailTemplateInput input = EmailTemplateInput.builder()
                    .notificationType(NotificationType.DUE_DAY_REMINDER)
                    .senderEmail(settings.getSenderEmail())
                    .recipients(List.of(profile.getBillingEmail()))
                    .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                            charge.getId(), NotificationType.DUE_DAY_REMINDER, today))
                    .tenantId(profile.getTenantId())
                    .tenantName(profile.getTenantNameSnapshot())
                    .concept(charge.getConcept())
                    .amountCop(charge.getAmountCop())
                    .dueDate(charge.getDueDate())
                    .paymentUrl(charge.getProviderPaymentUrl())
                    .reference(charge.getReference())
                    .build();
            notificationService.sendIdempotent(input, charge.getId());
            return true;
        }).orElse(false);
    }

    private int markOverdueAndAlertInternally(BillingSettings settings, LocalDate today) {
        List<BillingCharge> candidates = chargeRepository.findPendingDueOnOrBefore(today.minusDays(1));
        int marked = 0;
        for (BillingCharge charge : candidates) {
            if (!hasExceededGracePeriod(charge, settings, today)) {
                continue;
            }
            charge.markOverdue(dateCalculator.now());
            chargeRepository.save(charge);
            sendInternalOverdueAlert(charge, settings, today);
            marked++;
        }
        return marked;
    }

    private boolean hasExceededGracePeriod(BillingCharge charge, BillingSettings settings, LocalDate today) {
        if (charge.getChargeType() == ChargeType.MONTHLY) {
            LocalDate alertDate = dateCalculator.monthlyOverdueAlertDate(
                    charge.getDueDate(), settings.getMonthlyGraceDays());
            return !today.isBefore(alertDate);
        }
        return today.isAfter(charge.getDueDate());
    }

    private void sendInternalOverdueAlert(BillingCharge charge, BillingSettings settings, LocalDate today) {
        String tenantName = profileRepository.findByTenantId(charge.getTenantId())
                .map(BillingProfile::getTenantNameSnapshot)
                .orElse(charge.getTenantId());

        EmailTemplateInput input = EmailTemplateInput.builder()
                .notificationType(NotificationType.OVERDUE_INTERNAL_ALERT)
                .senderEmail(settings.getSenderEmail())
                .recipients(settings.getInternalAlertEmails())
                .idempotencyKey(BillingNotificationService.chargeNotificationKey(
                        charge.getId(), NotificationType.OVERDUE_INTERNAL_ALERT, today))
                .tenantId(charge.getTenantId())
                .tenantName(tenantName)
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .dueDate(charge.getDueDate())
                .reference(charge.getReference())
                .detailNote("Cobro marcado como OVERDUE tras vencer el plazo/día de gracia.")
                .build();
        notificationService.sendIdempotent(input, charge.getId());
    }
}
