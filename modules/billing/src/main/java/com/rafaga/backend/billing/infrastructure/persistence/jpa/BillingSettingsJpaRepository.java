package com.rafaga.backend.billing.infrastructure.persistence.jpa;

import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingSettingsEntity;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BillingSettingsJpaRepository extends JpaRepository<BillingSettingsEntity, Short> {
}
