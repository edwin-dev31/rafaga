package com.rafaga.backend.billing.application.dto;

import com.rafaga.backend.billing.domain.model.BillingCharge;
import java.util.List;
import lombok.Getter;
import lombok.experimental.SuperBuilder;

@Getter
@SuperBuilder
public class BillingChargeDetailDto extends BillingChargeDto {
    private final String tenantName;
    private final List<BillingNotificationDto> notifications;
    private final List<PaymentWebhookEventDto> webhookEvents;

    public static BillingChargeDetailDto from(
            BillingCharge charge,
            String tenantName,
            List<BillingNotificationDto> notifications,
            List<PaymentWebhookEventDto> webhookEvents) {
        return populateBase(BillingChargeDetailDto.builder(), charge)
                .tenantName(tenantName)
                .notifications(notifications)
                .webhookEvents(webhookEvents)
                .build();
    }
}
