package com.rafaga.backend.billing.application.service;

import com.rafaga.backend.billing.application.dto.PublicChargeLookupItemDto;
import com.rafaga.backend.billing.application.dto.PublicChargeLookupResponseDto;
import com.rafaga.backend.billing.application.dto.PublicPaymentInfoDto;
import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.application.port.out.repository.BillingProfileRepository;
import com.rafaga.backend.billing.application.service.automation.BillingWebhookService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.billing.domain.model.BillingProfile;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentCollectionQueryClient;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Serves the dedicated public payment portal ({@code pay.rafaga.app}):
 * <ul>
 *   <li>Looks up payable ({@code PENDING}/{@code OVERDUE}) charges by reference, customer document number, or tenantId.</li>
 *   <li>Returns payment instructions (QR + Bre-B key for FactusPay, checkout URL for Wompi) for a charge reference,
 *       automatically renewing expired FactusPay QRs and reconciling already-paid collections.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class BillingPublicPaymentService {

    private final BillingChargeRepository chargeRepository;
    private final BillingProfileRepository profileRepository;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final PlatformPaymentCredentialsPort credentialsPort;
    private final BillingWebhookService webhookService;
    private final BillingDateCalculator dateCalculator;

    @Transactional
    public PublicPaymentInfoDto getPaymentInfo(String reference) {
        if (reference == null || reference.isBlank()) {
            throw new BillingException(BillingErrorCode.BILLING_CHARGE_NOT_FOUND, "Charge reference must not be blank");
        }
        BillingCharge charge = chargeRepository.findByReference(reference.trim())
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_CHARGE_NOT_FOUND,
                        "Charge not found for reference: " + reference));

        String tenantName = profileRepository.findByTenantId(charge.getTenantId())
                .map(BillingProfile::getTenantNameSnapshot)
                .orElse(charge.getTenantId());

        String qrCodeDataUri = null;
        String paymentKey = charge.getProviderPaymentKey();
        Instant qrExpiresAt = charge.getProviderQrExpiresAt();

        if (charge.getPaymentProvider() == PaymentProvider.FACTUS_PAY && charge.isResendable()) {
            CollectionSnapshot snapshot = resolveOrRenewFactusPayCollection(charge);
            qrCodeDataUri = snapshot.qrCodeDataUri();
            paymentKey = snapshot.paymentKey();
            qrExpiresAt = snapshot.expiresAt();
        }

        return PublicPaymentInfoDto.builder()
                .reference(charge.getReference())
                .tenantName(tenantName)
                .concept(charge.getConcept())
                .amountCop(charge.getAmountCop())
                .currency(charge.getCurrency())
                .issueDate(charge.getIssueDate())
                .dueDate(charge.getDueDate())
                .status(charge.getStatus().name())
                .paymentProvider(charge.getPaymentProvider().name())
                .paymentUrl(charge.getProviderPaymentUrl())
                .paymentKey(paymentKey)
                .qrCodeDataUri(qrCodeDataUri)
                .qrExpiresAt(qrExpiresAt)
                .paidAt(charge.getPaidAt())
                .build();
    }

    @Transactional(readOnly = true)
    public PublicChargeLookupResponseDto lookupPayableCharges(String rawIdentifier) {
        if (rawIdentifier == null || rawIdentifier.isBlank()) {
            return new PublicChargeLookupResponseDto(List.of());
        }
        String identifier = rawIdentifier.trim();

        Map<String, BillingCharge> matchedCharges = new LinkedHashMap<>();
        Map<String, String> tenantNames = new LinkedHashMap<>();

        // 1. Direct charge reference match
        chargeRepository.findByReference(identifier)
                .filter(BillingCharge::isResendable)
                .ifPresent(charge -> {
                    matchedCharges.put(charge.getReference(), charge);
                    profileRepository.findByTenantId(charge.getTenantId())
                            .ifPresent(p -> tenantNames.put(p.getTenantId(), p.getTenantNameSnapshot()));
                });

        // 2. Customer document number (cedula/NIT) match
        List<BillingProfile> matchedProfiles = new ArrayList<>(
                profileRepository.findByCustomerDocumentNumber(identifier));

        // 3. Tenant ID match
        profileRepository.findByTenantId(identifier).ifPresent(profile -> {
            boolean alreadyIncluded = matchedProfiles.stream()
                    .anyMatch(p -> p.getTenantId().equals(profile.getTenantId()));
            if (!alreadyIncluded) {
                matchedProfiles.add(profile);
            }
        });

        if (!matchedProfiles.isEmpty()) {
            List<String> tenantIds = matchedProfiles.stream().map(BillingProfile::getTenantId).toList();
            matchedProfiles.forEach(p -> tenantNames.put(p.getTenantId(), p.getTenantNameSnapshot()));
            for (BillingCharge charge : chargeRepository.findPayableByTenantIds(tenantIds)) {
                matchedCharges.putIfAbsent(charge.getReference(), charge);
            }
        }

        List<PublicChargeLookupItemDto> items = matchedCharges.values().stream()
                .map(charge -> PublicChargeLookupItemDto.builder()
                        .reference(charge.getReference())
                        .tenantName(tenantNames.getOrDefault(charge.getTenantId(), charge.getTenantId()))
                        .concept(charge.getConcept())
                        .amountCop(charge.getAmountCop())
                        .currency(charge.getCurrency())
                        .dueDate(charge.getDueDate())
                        .status(charge.getStatus().name())
                        .paymentProvider(charge.getPaymentProvider().name())
                        .paymentUrl(charge.getProviderPaymentUrl())
                        .build())
                .toList();

        return new PublicChargeLookupResponseDto(items);
    }

    private CollectionSnapshot resolveOrRenewFactusPayCollection(BillingCharge charge) {
        PaymentGatewayCredentials credentials = credentialsPort.getCredentials(PaymentProvider.FACTUS_PAY);
        Instant now = dateCalculator.now();

        Optional<PaymentCollectionQueryClient> queryClientOpt =
                paymentGatewayRegistry.findCollectionQueryClient(PaymentProvider.FACTUS_PAY);
        if (queryClientOpt.isPresent()) {
            try {
                PaymentCollectionStatus remote = queryClientOpt.get().getCollection(credentials, charge.getReference());
                if (remote.status() == NormalizedTransactionStatus.APPROVED) {
                    webhookService.reconcileRemotePaidCollection(charge, remote);
                    return new CollectionSnapshot(remote.paymentKey(), null, remote.expiresAt());
                }
                boolean qrValid = remote.qrCodeDataUri() != null
                        && !remote.qrCodeDataUri().isBlank()
                        && (remote.expiresAt() == null || remote.expiresAt().isAfter(now));
                if (qrValid) {
                    updateChargeQrMetadataIfChanged(charge, remote.paymentKey(), remote.expiresAt(), now);
                    return new CollectionSnapshot(remote.paymentKey(), remote.qrCodeDataUri(), remote.expiresAt());
                }
            } catch (PaymentGatewayException ignored) {
                // Fall through to renew/recreate via POST /v1/collections.
            }
        }

        try {
            CreatePaymentLinkRequest renewRequest = new CreatePaymentLinkRequest(
                    charge.getConcept(),
                    charge.getConcept(),
                    charge.amountInMinorUnits(),
                    charge.getCurrency(),
                    charge.getReference(),
                    true,
                    false,
                    credentialsPort.defaultExpirationSeconds(PaymentProvider.FACTUS_PAY));
            PaymentLinkResult renewed = paymentGatewayRegistry.getClient(PaymentProvider.FACTUS_PAY)
                    .createPaymentLink(credentials, renewRequest);
            updateChargeQrMetadataIfChanged(charge, renewed.paymentKey(), renewed.expiresAt(), now);
            return new CollectionSnapshot(renewed.paymentKey(), renewed.qrCodeDataUri(), renewed.expiresAt());
        } catch (PaymentGatewayException ex) {
            throw new BillingException(
                    BillingErrorCode.BILLING_PAYMENT_PROVIDER_ERROR,
                    "Failed to retrieve or renew FactusPay QR: " + ex.getMessage(),
                    ex);
        }
    }

    private void updateChargeQrMetadataIfChanged(
            BillingCharge charge,
            String paymentKey,
            Instant expiresAt,
            Instant now) {
        if (charge.getStatus() != ChargeStatus.PENDING && charge.getStatus() != ChargeStatus.OVERDUE) {
            return;
        }
        boolean keyChanged = paymentKey != null && !paymentKey.equals(charge.getProviderPaymentKey());
        boolean expiryChanged = expiresAt != null && !expiresAt.equals(charge.getProviderQrExpiresAt());
        if (keyChanged || expiryChanged) {
            charge.refreshPaymentCollection(paymentKey, expiresAt, now);
            chargeRepository.save(charge);
        }
    }

    private record CollectionSnapshot(String paymentKey, String qrCodeDataUri, Instant expiresAt) {
    }
}
