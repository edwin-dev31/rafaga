package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingProfileDetailDto;
import com.rafaga.backend.billing.application.dto.BillingProfileSummaryDto;
import com.rafaga.backend.billing.application.port.out.TenantLookupPort;
import com.rafaga.backend.billing.application.port.out.TenantSummary;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.domain.model.vo.CommercialTerms;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class BillingProfileService {

    private static final String NOT_ACTIVATED = "NOT_ACTIVATED";

    private final BillingProfileRepository profileRepository;
    private final BillingChargeRepository chargeRepository;
    private final TenantLookupPort tenantLookupPort;
    private final BillingDateCalculator dateCalculator;

    @Transactional
    public BillingProfileDetailDto upsertProfile(
            String tenantId,
            UpsertBillingProfileCommand command,
            String actor) {
        TenantSummary tenant = requireTenant(tenantId);
        CommercialTerms terms = CommercialTerms.builder()
                .tenantNameSnapshot(tenant.name())
                .planIdSnapshot(tenant.planId())
                .billingEmail(command.getBillingEmail())
                .customerDocumentNumber(command.getCustomerDocumentNumber())
                .developmentTotalCop(command.getDevelopmentTotalCop())
                .developmentFirstCop(command.getDevelopmentFirstCop())
                .developmentSecondCop(command.getDevelopmentSecondCop())
                .monthlyAmountCop(command.getMonthlyAmountCop())
                .notes(command.getNotes())
                .build();

        BillingProfile profile = profileRepository.findByTenantId(tenant.tenantId())
                .map(existing -> updateExistingProfile(existing, terms, actor))
                .orElseGet(() -> BillingProfile.create(tenant.tenantId(), terms, actor, dateCalculator.now()));

        BillingProfile saved = profileRepository.save(profile);
        return buildDetailDto(saved);
    }

    @Transactional(readOnly = true)
    public BillingProfileDetailDto getProfileDetail(String tenantId) {
        requireTenant(tenantId);
        BillingProfile profile = profileRepository.findByTenantId(tenantId)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PROFILE_NOT_FOUND,
                        "Billing profile not found for tenant: " + tenantId));
        return buildDetailDto(profile);
    }

    @Transactional(readOnly = true)
    public List<BillingProfileSummaryDto> listProfiles(
            SubscriptionStatus subscriptionStatus,
            Boolean hasOverdue) {
        return profileRepository.findAll().stream()
                .filter(p -> subscriptionStatus == null || p.getSubscriptionStatus() == subscriptionStatus)
                .map(this::buildSummaryDto)
                .filter(dto -> hasOverdue == null || (dto.getOverdueChargesCount() > 0) == hasOverdue)
                .toList();
    }

    BillingProfileDetailDto buildDetailDto(BillingProfile profile) {
        List<BillingCharge> charges = chargeRepository.findByTenantId(profile.getTenantId());
        Optional<BillingCharge> devFirst = latestOfType(charges, ChargeType.DEVELOPMENT_FIRST);
        Optional<BillingCharge> devSecond = latestOfType(charges, ChargeType.DEVELOPMENT_SECOND);
        boolean hasActiveMonthly = charges.stream().anyMatch(c ->
                c.getChargeType() == ChargeType.MONTHLY
                        && (c.getStatus() == ChargeStatus.PENDING || c.getStatus() == ChargeStatus.OVERDUE));

        return BillingProfileDetailDto.builder()
                .profileId(profile.getId())
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantNameSnapshot())
                .planId(profile.getPlanIdSnapshot())
                .billingEmail(profile.getBillingEmail())
                .customerDocumentNumber(profile.getCustomerDocumentNumber())
                .developmentTotalCop(profile.getDevelopmentTotalCop())
                .developmentFirstCop(profile.getDevelopmentFirstCop())
                .developmentSecondCop(profile.getDevelopmentSecondCop())
                .developmentFirstStatus(devFirst.map(c -> c.getStatus().name()).orElse(NOT_ACTIVATED))
                .developmentFirstChargeId(devFirst.map(BillingCharge::getId).orElse(null))
                .developmentSecondStatus(devSecond.map(c -> c.getStatus().name()).orElse(NOT_ACTIVATED))
                .developmentSecondChargeId(devSecond.map(BillingCharge::getId).orElse(null))
                .monthlyAmountCop(profile.getMonthlyAmountCop())
                .subscriptionStatus(profile.getSubscriptionStatus().name())
                .subscriptionStartDate(profile.getSubscriptionStartDate())
                .billingDayOfMonth(profile.getBillingDayOfMonth())
                .nextDueDate(profile.getNextDueDate())
                .hasActiveMonthlyCharge(hasActiveMonthly)
                .notes(profile.getNotes())
                .updatedAt(profile.getUpdatedAt())
                .build();
    }

    private BillingProfileSummaryDto buildSummaryDto(BillingProfile profile) {
        List<BillingCharge> charges = chargeRepository.findByTenantId(profile.getTenantId());
        String devFirstStatus = latestOfType(charges, ChargeType.DEVELOPMENT_FIRST)
                .map(c -> c.getStatus().name())
                .orElse(NOT_ACTIVATED);
        String devSecondStatus = latestOfType(charges, ChargeType.DEVELOPMENT_SECOND)
                .map(c -> c.getStatus().name())
                .orElse(NOT_ACTIVATED);
        int overdueCount = (int) charges.stream()
                .filter(c -> c.getStatus() == ChargeStatus.OVERDUE)
                .count();

        return BillingProfileSummaryDto.builder()
                .profileId(profile.getId())
                .tenantId(profile.getTenantId())
                .tenantName(profile.getTenantNameSnapshot())
                .planId(profile.getPlanIdSnapshot())
                .billingEmail(profile.getBillingEmail())
                .customerDocumentNumber(profile.getCustomerDocumentNumber())
                .developmentTotalCop(profile.getDevelopmentTotalCop())
                .developmentFirstStatus(devFirstStatus)
                .developmentSecondStatus(devSecondStatus)
                .monthlyAmountCop(profile.getMonthlyAmountCop())
                .subscriptionStatus(profile.getSubscriptionStatus().name())
                .nextDueDate(profile.getNextDueDate())
                .overdueChargesCount(overdueCount)
                .build();
    }

    private BillingProfile updateExistingProfile(
            BillingProfile existing,
            CommercialTerms terms,
            String actor) {
        boolean firstIssued = chargeRepository.existsActiveOrPaidDevelopmentCharge(
                existing.getTenantId(), ChargeType.DEVELOPMENT_FIRST);
        existing.updateCommercialTerms(terms, firstIssued, actor, dateCalculator.now());
        return existing;
    }

    private TenantSummary requireTenant(String tenantId) {
        return tenantLookupPort.findById(tenantId)
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_TENANT_NOT_FOUND,
                        "Tenant not found: " + tenantId));
    }

    private static Optional<BillingCharge> latestOfType(List<BillingCharge> charges, ChargeType type) {
        return charges.stream()
                .filter(c -> c.getChargeType() == type)
                .findFirst();
    }
}
