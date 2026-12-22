package com.rafaga.backend.payments.spi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.payments.spi.exception.UnsupportedPaymentProviderException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.NormalizedPaymentEvent;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.rafaga.backend.payments.spi.port.PaymentGatewayClient;
import com.rafaga.backend.payments.spi.port.PaymentWebhookVerifier;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PaymentGatewayRegistryTest {

    @Test
    void resolvesRegisteredClientAndWebhookVerifier() {
        PaymentGatewayClient client = stubClient(PaymentProvider.WOMPI);
        PaymentWebhookVerifier verifier = stubVerifier(PaymentProvider.WOMPI);

        PaymentGatewayRegistry registry = new PaymentGatewayRegistry(List.of(client), List.of(verifier));

        assertThat(registry.getClient(PaymentProvider.WOMPI)).isSameAs(client);
        assertThat(registry.getWebhookVerifier(PaymentProvider.WOMPI)).isSameAs(verifier);
        assertThat(PaymentProvider.fromCode("wompi")).contains(PaymentProvider.WOMPI);
        assertThat(PaymentProvider.fromCode("factus_pay")).contains(PaymentProvider.FACTUS_PAY);
        assertThat(PaymentProvider.fromCode("unknown")).isEmpty();
    }

    @Test
    void throwsUnsupportedWhenProviderNotRegistered() {
        PaymentGatewayRegistry registry = new PaymentGatewayRegistry(List.of(), List.of());

        assertThatThrownBy(() -> registry.getClient(PaymentProvider.WOMPI))
                .isInstanceOf(UnsupportedPaymentProviderException.class);
        assertThatThrownBy(() -> registry.getWebhookVerifier(PaymentProvider.WOMPI))
                .isInstanceOf(UnsupportedPaymentProviderException.class);
    }

    @Test
    void rejectsDuplicateProviderRegistration() {
        PaymentGatewayClient first = stubClient(PaymentProvider.WOMPI);
        PaymentGatewayClient second = stubClient(PaymentProvider.WOMPI);

        assertThatThrownBy(() -> new PaymentGatewayRegistry(List.of(first, second), List.of()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Duplicate");
    }

    @Test
    void redactsSecretsInCredentialsToString() {
        PaymentGatewayCredentials credentials = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "https://sandbox.wompi.co",
                "https://checkout.wompi.co/l",
                "prv_super_secret",
                "events_super_secret");

        String rendered = credentials.toString();
        assertThat(rendered).doesNotContain("prv_super_secret");
        assertThat(rendered).doesNotContain("events_super_secret");
        assertThat(rendered).contains("[REDACTED]");
    }

    private static PaymentGatewayClient stubClient(PaymentProvider provider) {
        return new PaymentGatewayClient() {
            @Override
            public PaymentProvider provider() {
                return provider;
            }

            @Override
            public PaymentLinkResult createPaymentLink(
                    PaymentGatewayCredentials credentials,
                    CreatePaymentLinkRequest request) {
                return new PaymentLinkResult(provider, "stub_id", "https://example.test/stub_id");
            }
        };
    }

    private static PaymentWebhookVerifier stubVerifier(PaymentProvider provider) {
        return new PaymentWebhookVerifier() {
            @Override
            public PaymentProvider provider() {
                return provider;
            }

            @Override
            public NormalizedPaymentEvent verifyAndParse(
                    PaymentGatewayCredentials credentials,
                    Map<String, String> headers,
                    String rawBody) {
                return new NormalizedPaymentEvent(
                        provider,
                        "key",
                        "transaction.updated",
                        "tx-1",
                        "link-1",
                        "ref-1",
                        NormalizedTransactionStatus.APPROVED,
                        1000L,
                        "COP",
                        "CARD",
                        rawBody);
            }
        };
    }
}
