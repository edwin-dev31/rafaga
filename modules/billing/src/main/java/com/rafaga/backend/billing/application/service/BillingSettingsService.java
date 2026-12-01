package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.command.UpdateBillingSettingsCommand;
import com.rafaga.backend.billing.application.dto.BillingSettingsDto;
import com.rafaga.backend.billing.application.port.out.repository.BillingSettingsRepository;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.vo.BillingSettingsUpdate;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BillingSettingsService {

    private final BillingSettingsRepository settingsRepository;
    private final BillingDateCalculator dateCalculator;

    @Transactional(readOnly = true)
    public BillingSettings loadSettings() {
        return settingsRepository.findSingleton()
                .orElseGet(() -> BillingSettings.defaults(dateCalculator.now()));
    }

    @Transactional(readOnly = true)
    public BillingSettingsDto getSettings() {
        return BillingSettingsDto.from(loadSettings());
    }

    @Transactional
    public BillingSettingsDto updateSettings(UpdateBillingSettingsCommand command, String actor) {
        BillingSettings current = loadSettings();
        BillingSettingsUpdate update = BillingSettingsUpdate.builder()
                .defaultPaymentProvider(command.getDefaultPaymentProvider())
                .defaultDevFirstPercent(command.getDefaultDevFirstPercent())
                .defaultDevSecondPercent(command.getDefaultDevSecondPercent())
                .defaultDevFirstDueDays(command.getDefaultDevFirstDueDays())
                .defaultDevSecondDueDays(command.getDefaultDevSecondDueDays())
                .monthlyReminderDaysBefore(command.getMonthlyReminderDaysBefore())
                .monthlySendDueDayReminder(command.isMonthlySendDueDayReminder())
                .monthlyGraceDays(command.getMonthlyGraceDays())
                .internalAlertEmails(command.getInternalAlertEmails())
                .senderEmail(command.getSenderEmail())
                .timezone(command.getTimezone())
                .planDefaults(command.getPlanDefaults())
                .build();

        current.update(update, actor, dateCalculator.now());
        BillingSettings saved = settingsRepository.save(current);
        return BillingSettingsDto.from(saved);
    }
}
