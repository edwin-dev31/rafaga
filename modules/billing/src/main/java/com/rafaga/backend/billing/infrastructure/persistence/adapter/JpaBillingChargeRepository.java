package com.rafaga.backend.billing.infrastructure.persistence.adapter;

import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.infrastructure.persistence.entity.BillingChargeEntity;
import com.rafaga.backend.billing.infrastructure.persistence.jpa.BillingChargeJpaRepository;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import jakarta.persistence.criteria.Predicate;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class JpaBillingChargeRepository implements BillingChargeRepository {

    private final BillingChargeJpaRepository jpaRepository;

    @Override
    public Optional<BillingCharge> findById(UUID chargeId) {
        return jpaRepository.findById(chargeId).map(this::toDomain);
    }

    @Override
    public Optional<BillingCharge> findByProviderPaymentLinkId(PaymentProvider provider, String paymentLinkId) {
        return jpaRepository.findByPaymentProviderAndProviderPaymentLinkId(provider.name(), paymentLinkId)
                .map(this::toDomain);
    }

    @Override
    public Optional<BillingCharge> findByReference(String reference) {
        return jpaRepository.findByReference(reference).map(this::toDomain);
    }

    @Override
    public boolean existsActiveOrPaidDevelopmentCharge(String tenantId, ChargeType chargeType) {
        return jpaRepository.existsByTenantIdAndChargeTypeAndStatusNot(
                tenantId, chargeType.name(), ChargeStatus.CANCELLED.name());
    }

    @Override
    public boolean existsActiveOrPaidMonthlyCharge(String tenantId, String billingPeriod) {
        return jpaRepository.existsByTenantIdAndChargeTypeAndBillingPeriodAndStatusNot(
                tenantId, ChargeType.MONTHLY.name(), billingPeriod, ChargeStatus.CANCELLED.name());
    }

    @Override
    public List<BillingCharge> findByTenantId(String tenantId) {
        return jpaRepository.findByTenantIdOrderByCreatedAtDesc(tenantId).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingCharge> findByFilters(String tenantId, ChargeType chargeType, ChargeStatus status) {
        Specification<BillingChargeEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (tenantId != null) {
                predicates.add(cb.equal(root.get("tenantId"), tenantId));
            }
            if (chargeType != null) {
                predicates.add(cb.equal(root.get("chargeType"), chargeType.name()));
            }
            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status.name()));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return jpaRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt")).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingCharge> findPendingDueOn(LocalDate dueDate) {
        return jpaRepository.findByStatusAndDueDate(ChargeStatus.PENDING.name(), dueDate).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingCharge> findPendingDueOnOrBefore(LocalDate cutoffDueDate) {
        return jpaRepository.findByStatusAndDueDateLessThanEqual(ChargeStatus.PENDING.name(), cutoffDueDate).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public List<BillingCharge> findPaid(String tenantId, Instant from, Instant to) {
        Specification<BillingChargeEntity> spec = (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            predicates.add(cb.equal(root.get("status"), ChargeStatus.PAID.name()));
            if (tenantId != null) {
                predicates.add(cb.equal(root.get("tenantId"), tenantId));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("paidAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("paidAt"), to));
            }
            return cb.and(predicates.toArray(Predicate[]::new));
        };
        return jpaRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "paidAt")).stream()
                .map(this::toDomain)
                .toList();
    }

    @Override
    public BillingCharge save(BillingCharge charge) {
        return toDomain(jpaRepository.save(toEntity(charge)));
    }

    private BillingCharge toDomain(BillingChargeEntity entity) {
        return BillingCharge.builder()
                .id(entity.getId())
                .tenantId(entity.getTenantId())
                .billingProfileId(entity.getBillingProfileId())
                .chargeType(ChargeType.valueOf(entity.getChargeType()))
                .status(ChargeStatus.valueOf(entity.getStatus()))
                .billingPeriod(entity.getBillingPeriod())
                .concept(entity.getConcept())
                .amountCop(entity.getAmountCop())
                .currency(entity.getCurrency())
                .issueDate(entity.getIssueDate())
                .dueDate(entity.getDueDate())
                .reference(entity.getReference())
                .paymentProvider(PaymentProvider.valueOf(entity.getPaymentProvider()))
                .providerPaymentLinkId(entity.getProviderPaymentLinkId())
                .providerPaymentUrl(entity.getProviderPaymentUrl())
                .providerTransactionId(entity.getProviderTransactionId())
                .paymentMethodType(entity.getPaymentMethodType())
                .paidAt(entity.getPaidAt())
                .overdueAt(entity.getOverdueAt())
                .cancelledAt(entity.getCancelledAt())
                .cancelReason(entity.getCancelReason())
                .createdAt(entity.getCreatedAt())
                .createdBy(entity.getCreatedBy())
                .updatedAt(entity.getUpdatedAt())
                .build();
    }

    private BillingChargeEntity toEntity(BillingCharge charge) {
        return BillingChargeEntity.builder()
                .id(charge.getId())
                .tenantId(charge.getTenantId())
                .billingProfileId(charge.getBillingProfileId())
                .chargeType(charge.getChargeType().name())
                .status(charge.getStatus().name())
                .billingPeriod(charge.getBillingPeriod())
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .currency(charge.getCurrency())
                .issueDate(charge.getIssueDate())
                .dueDate(charge.getDueDate())
                .reference(charge.getReference())
                .paymentProvider(charge.getPaymentProvider().name())
                .providerPaymentLinkId(charge.getProviderPaymentLinkId())
                .providerPaymentUrl(charge.getProviderPaymentUrl())
                .providerTransactionId(charge.getProviderTransactionId())
                .paymentMethodType(charge.getPaymentMethodType())
                .paidAt(charge.getPaidAt())
                .overdueAt(charge.getOverdueAt())
                .cancelledAt(charge.getCancelledAt())
                .cancelReason(charge.getCancelReason())
                .createdAt(charge.getCreatedAt())
                .createdBy(charge.getCreatedBy())
                .updatedAt(charge.getUpdatedAt())
                .build();
    }
}
