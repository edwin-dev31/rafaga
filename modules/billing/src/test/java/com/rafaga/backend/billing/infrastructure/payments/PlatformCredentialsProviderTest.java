package com.rafaga.backend.billing.infrastructure.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import com.rafaga.backend.payments.spi.exception.UnsupportedPaymentProviderException;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import org.junit.jupiter.api.Test;

class PlatformCredentialsProviderTest {

    @Test
    void returnsWompiPlatformCredentialsFromBillingProperties() {
        BillingProperties properties = new BillingProperties();
        properties.getProviders().getWompi().setBaseUrl("https://production.wompi.co");
        properties.getProviders().getWompi().setCheckoutBaseUrl("https://checkout.wompi.co/l");
        properties.getProviders().getWompi().setPrivateKey("prv_prod_rafaga");
        properties.getProviders().getWompi().setEventsSecret("prod_events_secret");

        PlatformCredentialsProvider provider = new PlatformCredentialsProvider(properties);
        PaymentGatewayCredentials credentials = provider.getCredentials(PaymentProvider.WOMPI);

        assertThat(credentials.provider()).isEqualTo(PaymentProvider.WOMPI);
        assertThat(credentials.baseUrl()).isEqualTo("https://production.wompi.co");
        assertThat(credentials.checkoutBaseUrl()).isEqualTo("https://checkout.wompi.co/l");
        assertThat(credentials.privateKey()).isEqualTo("prv_prod_rafaga");
        assertThat(credentials.eventsSecret()).isEqualTo("prod_events_secret");
    }

    @Test
    void returnsFactusPayPlatformCredentialsAndExpirationFromBillingProperties() {
        BillingProperties properties = new BillingProperties();
        properties.getProviders().getFactusPay().setBaseUrl("https://pay-api-sandbox.factus.com.co");
        properties.getProviders().getFactusPay().setCheckoutBaseUrl("https://pay.rafaga.app");
        properties.getProviders().getFactusPay().setApiToken("1|sandbox_token");
        properties.getProviders().getFactusPay().setWebhookKey("factus_webhook_secret_32_chars_min");
        properties.getProviders().getFactusPay().setQrExpirationSeconds(43200);

        PlatformCredentialsProvider provider = new PlatformCredentialsProvider(properties);
        PaymentGatewayCredentials credentials = provider.getCredentials(PaymentProvider.FACTUS_PAY);

        assertThat(credentials.provider()).isEqualTo(PaymentProvider.FACTUS_PAY);
        assertThat(credentials.baseUrl()).isEqualTo("https://pay-api-sandbox.factus.com.co");
        assertThat(credentials.checkoutBaseUrl()).isEqualTo("https://pay.rafaga.app");
        assertThat(credentials.privateKey()).isEqualTo("1|sandbox_token");
        assertThat(credentials.eventsSecret()).isEqualTo("factus_webhook_secret_32_chars_min");
        assertThat(provider.defaultExpirationSeconds(PaymentProvider.FACTUS_PAY)).isEqualTo(43200);
        assertThat(provider.defaultExpirationSeconds(PaymentProvider.WOMPI)).isNull();
    }

    @Test
    void throwsUnsupportedWhenProviderIsNull() {
        PlatformCredentialsProvider provider = new PlatformCredentialsProvider(new BillingProperties());

        assertThatThrownBy(() -> provider.getCredentials(null))
                .isInstanceOf(UnsupportedPaymentProviderException.class);
    }
}
