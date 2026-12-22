package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingProfileEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingProfileJpaRepository;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JpaBillingProfileRepository implements BillingProfileRepository {

    private final BillingProfileJpaRepository jpaRepository;

    @Override
    public Optional<BillingProfile> findByTenantId(String tenantId) {
        return jpaRepository.findByTenantId(tenantId).map(this::toDomain);
    }

    @Override
    public List<BillingProfile> findByCustomerDocumentNumber(String customerDocumentNumber) {
        return jpaRepository.findByCustomerDocumentNumber(customerDocumentNumber).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingProfile> findAll() {
        return jpaRepository.findAll().stream().map(this::toDomain).toList();
    }

    @Override
    public List<BillingProfile> findActiveDueForEmission(LocalDate maxNextDueDate) {
        return jpaRepository
                .findBySubscriptionStatusAndNextDueDateLessThanEqual(SubscriptionStatus.ACTIVE.name(), maxNextDueDate)
                .stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public BillingProfile save(BillingProfile profile) {
        return toDomain(jpaRepository.save(toEntity(profile)));
    }

    private BillingProfile toDomain(BillingProfileEntity entity) {
        return BillingProfile.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .tenantNameSnapshot(entity.getTenantNameSnapshot())
                .planIdSnapshot(entity.getPlanIdSnapshot())
                .billingEmail(entity.getBillingEmail())
                .customerDocumentNumber(entity.getCustomerDocumentNumber())
                .developmentTotalCop(entity.getDevelopmentTotalCop())
                .developmentFirstCop(entity.getDevelopmentFirstCop())
                .developmentSecondCop(entity.getDevelopmentSecondCop())
                .monthlyAmountCop(entity.getMonthlyAmountCop())
                .subscriptionStatus(SubscriptionStatus.valueOf(entity.getSubscriptionStatus()))
                .subscriptionStartDate(entity.getSubscriptionStartDate())
                .billingDayOfMonth(entity.getBillingDayOfMonth() == null ? null : entity.getBillingDayOfMonth().intValue())
                .nextDueDate(entity.getNextDueDate())
                .notes(entity.getNotes())
                .createdAt(entity.getCreatedAt())
                .createdBy(entity.getCreatedBy())
                .updatedAt(entity.getUpdatedAt())
                .updatedBy(entity.getUpdatedBy())
                .build();
    }

    private BillingProfileEntity toEntity(BillingProfile profile) {
        return BillingProfileEntity.builder()
                .id(profile.getId())
                .tenantId(profile.getTenantId())
                .tenantNameSnapshot(profile.getTenantNameSnapshot())
                .planIdSnapshot(profile.getPlanIdSnapshot())
                .billingEmail(profile.getBillingEmail())
                .customerDocumentNumber(profile.getCustomerDocumentNumber())
                .developmentTotalCop(profile.getDevelopmentTotalCop())
                .developmentFirstCop(profile.getDevelopmentFirstCop())
                .developmentSecondCop(profile.getDevelopmentSecondCop())
                .monthlyAmountCop(profile.getMonthlyAmountCop())
                .subscriptionStatus(profile.getSubscriptionStatus().name())
                .subscriptionStartDate(profile.getSubscriptionStartDate())
                .billingDayOfMonth(profile.getBillingDayOfMonth() == null ? null : profile.getBillingDayOfMonth().shortValue())
                .nextDueDate(profile.getNextDueDate())
                .notes(profile.getNotes())
                .createdAt(profile.getCreatedAt())
                .createdBy(profile.getCreatedBy())
                .updatedAt(profile.getUpdatedAt())
                .updatedBy(profile.getUpdatedBy())
                .build();
    }
}
