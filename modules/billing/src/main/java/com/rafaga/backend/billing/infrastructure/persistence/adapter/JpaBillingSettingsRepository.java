package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import com.rafaga.backend.billing.application.port.out.repository.BillingSettingsRepository;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingSettingsEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingSettingsJpaRepository;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Repository
@RequiredArgsConstructor
public class JpaBillingSettingsRepository implements BillingSettingsRepository {

    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() { };
    private static final TypeReference<Map<String, PlanDefaultPricing>> PLAN_MAP = new TypeReference<>() { };

    private final BillingSettingsJpaRepository jpaRepository;
    private final ObjectMapper objectMapper;

    @Override
    public Optional<BillingSettings> findSingleton() {
        return jpaRepository.findById(BillingSettings.SINGLETON_ID).map(this::toDomain);
    }

    @Override
    public BillingSettings save(BillingSettings settings) {
        BillingSettingsEntity saved = jpaRepository.save(toEntity(settings));
        return toDomain(saved);
    }

    private BillingSettings toDomain(BillingSettingsEntity entity) {
        return BillingSettings.builder()
                .id(entity.getId())
                .defaultPaymentProvider(PaymentProvider.valueOf(entity.getDefaultPaymentProvider()))
                .defaultDevFirstPercent(entity.getDefaultDevFirstPercent())
                .defaultDevSecondPercent(entity.getDefaultDevSecondPercent())
                .defaultDevFirstDueDays(entity.getDefaultDevFirstDueDays())
                .defaultDevSecondDueDays(entity.getDefaultDevSecondDueDays())
                .monthlyReminderDaysBefore(entity.getMonthlyReminderDaysBefore())
                .monthlySendDueDayReminder(entity.isMonthlySendDueDayReminder())
                .monthlyGraceDays(entity.getMonthlyGraceDays())
                .internalAlertEmails(objectMapper.readValue(entity.getInternalAlertEmailsJson(), STRING_LIST))
                .senderEmail(entity.getSenderEmail())
                .timezone(entity.getTimezone())
                .planDefaults(objectMapper.readValue(entity.getPlanDefaultsJson(), PLAN_MAP))
                .updatedAt(entity.getUpdatedAt())
                .updatedBy(entity.getUpdatedBy())
                .build();
    }

    private BillingSettingsEntity toEntity(BillingSettings settings) {
        return BillingSettingsEntity.builder()
                .id(settings.getId())
                .defaultPaymentProvider(settings.getDefaultPaymentProvider().name())
                .defaultDevFirstPercent((short) settings.getDefaultDevFirstPercent())
                .defaultDevSecondPercent((short) settings.getDefaultDevSecondPercent())
                .defaultDevFirstDueDays((short) settings.getDefaultDevFirstDueDays())
                .defaultDevSecondDueDays((short) settings.getDefaultDevSecondDueDays())
                .monthlyReminderDaysBefore((short) settings.getMonthlyReminderDaysBefore())
                .monthlySendDueDayReminder(settings.isMonthlySendDueDayReminder())
                .monthlyGraceDays((short) settings.getMonthlyGraceDays())
                .internalAlertEmailsJson(objectMapper.writeValueAsString(settings.getInternalAlertEmails()))
                .senderEmail(settings.getSenderEmail())
                .timezone(settings.getTimezone())
                .planDefaultsJson(objectMapper.writeValueAsString(settings.getPlanDefaults()))
                .updatedAt(settings.getUpdatedAt())
                .updatedBy(settings.getUpdatedBy())
                .build();
    }
}
