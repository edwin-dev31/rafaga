package com.rafaga.backend.billing.application.port.out.repository;

import com.rafaga.backend.billing.domain.model.BillingSettings;
import java.util.Optional;

public interface BillingSettingsRepository {

    Optional<BillingSettings> findSingleton();

    BillingSettings save(BillingSettings settings);
}
