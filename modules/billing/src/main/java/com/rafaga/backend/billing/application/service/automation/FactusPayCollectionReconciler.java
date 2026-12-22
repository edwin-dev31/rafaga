package com.rafaga.backend.billing.application.service.automation;

import com.rafaga.backend.billing.application.port.out.PlatformPaymentCredentialsPort;
import com.rafaga.backend.billing.application.port.out.repository.BillingChargeRepository;
import com.rafaga.backend.billing.domain.model.BillingCharge;
import com.rafaga.backend.payments.spi.PaymentGatewayRegistry;
import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentCollectionQueryClient;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Periodically reconciles {@code PENDING}/{@code OVERDUE} FactusPay charges against
 * {@code GET /v1/collections/{reference}} as a safety net when webhooks are delayed or missed.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FactusPayCollectionReconciler {

    private final BillingChargeRepository chargeRepository;
    private final PaymentGatewayRegistry paymentGatewayRegistry;
    private final PlatformPaymentCredentialsPort credentialsPort;
    private final BillingWebhookService webhookService;

    public int reconcilePayableFactusPayCharges() {
        Optional<PaymentCollectionQueryClient> queryClientOpt =
                paymentGatewayRegistry.findCollectionQueryClient(PaymentProvider.FACTUS_PAY);
        if (queryClientOpt.isEmpty()) {
            return 0;
        }
        List<BillingCharge> payable = chargeRepository.findPayableByProvider(PaymentProvider.FACTUS_PAY);
        if (payable.isEmpty()) {
            return 0;
        }

        PaymentGatewayCredentials credentials = credentialsPort.getCredentials(PaymentProvider.FACTUS_PAY);
        if (credentials.baseUrl() == null || credentials.baseUrl().isBlank()
                || credentials.privateKey() == null || credentials.privateKey().isBlank()) {
            return 0;
        }

        PaymentCollectionQueryClient queryClient = queryClientOpt.get();
        int reconciled = 0;
        for (BillingCharge charge : payable) {
            try {
                PaymentCollectionStatus remote = queryClient.getCollection(credentials, charge.getReference());
                if (webhookService.reconcileRemotePaidCollection(charge, remote)) {
                    reconciled++;
                }
            } catch (PaymentGatewayException ex) {
                log.warn("Failed to reconcile FactusPay charge reference={}: {}", charge.getReference(), ex.getMessage());
            }
        }
        return reconciled;
    }
}
