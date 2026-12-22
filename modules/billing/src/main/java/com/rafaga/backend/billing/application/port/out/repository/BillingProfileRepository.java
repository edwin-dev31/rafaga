package com.rafaga.backend.billing.application.port.out.repository;

import com.rafaga.backend.billing.domain.model.BillingProfile;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface BillingProfileRepository {

    Optional<BillingProfile> findByTenantId(String tenantId);

    List<BillingProfile> findByCustomerDocumentNumber(String customerDocumentNumber);

    List<BillingProfile> findAll();

    List<BillingProfile> findActiveDueForEmission(LocalDate maxNextDueDate);

    BillingProfile save(BillingProfile profile);
}
