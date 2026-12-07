package com.rafaga.backend.billing.application.command;

import com.rafaga.backend.billing.domain.model.vo.BillingSettingsUpdate;
import lombok.experimental.SuperBuilder;

@SuperBuilder
public class UpdateBillingSettingsCommand extends BillingSettingsUpdate {
}
