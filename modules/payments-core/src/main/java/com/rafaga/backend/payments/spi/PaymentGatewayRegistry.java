package com.rafaga.backend.payments.spi;

import com.rafaga.backend.payments.spi.exception.UnsupportedPaymentProviderException;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentGatewayClient;
import com.rafaga.backend.payments.spi.port.PaymentWebhookVerifier;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
public class PaymentGatewayRegistry {

    private final Map<PaymentProvider, PaymentGatewayClient> clients;
    private final Map<PaymentProvider, PaymentWebhookVerifier> webhookVerifiers;

    public PaymentGatewayRegistry(
            List<PaymentGatewayClient> clientList,
            List<PaymentWebhookVerifier> verifierList) {
        EnumMap<PaymentProvider, PaymentGatewayClient> clientMap = new EnumMap<>(PaymentProvider.class);
        if (clientList != null) {
            for (PaymentGatewayClient client : clientList) {
                Objects.requireNonNull(client, "client must not be null");
                PaymentProvider provider = Objects.requireNonNull(client.provider(), "client provider must not be null");
                if (clientMap.put(provider, client) != null) {
                    throw new IllegalStateException("Duplicate PaymentGatewayClient registered for provider: " + provider);
                }
            }
        }

        EnumMap<PaymentProvider, PaymentWebhookVerifier> verifierMap = new EnumMap<>(PaymentProvider.class);
        if (verifierList != null) {
            for (PaymentWebhookVerifier verifier : verifierList) {
                Objects.requireNonNull(verifier, "verifier must not be null");
                PaymentProvider provider = Objects.requireNonNull(verifier.provider(), "verifier provider must not be null");
                if (verifierMap.put(provider, verifier) != null) {
                    throw new IllegalStateException("Duplicate PaymentWebhookVerifier registered for provider: " + provider);
                }
            }
        }

        this.clients = Map.copyOf(clientMap);
        this.webhookVerifiers = Map.copyOf(verifierMap);
    }

    public PaymentGatewayClient getClient(PaymentProvider provider) {
        return findClient(provider)
                .orElseThrow(() -> new UnsupportedPaymentProviderException(
                        "No PaymentGatewayClient registered for provider: " + provider));
    }

    public Optional<PaymentGatewayClient> findClient(PaymentProvider provider) {
        if (provider == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(clients.get(provider));
    }

    public PaymentWebhookVerifier getWebhookVerifier(PaymentProvider provider) {
        return findWebhookVerifier(provider)
                .orElseThrow(() -> new UnsupportedPaymentProviderException(
                        "No PaymentWebhookVerifier registered for provider: " + provider));
    }

    public Optional<PaymentWebhookVerifier> findWebhookVerifier(PaymentProvider provider) {
        if (provider == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(webhookVerifiers.get(provider));
    }
}
