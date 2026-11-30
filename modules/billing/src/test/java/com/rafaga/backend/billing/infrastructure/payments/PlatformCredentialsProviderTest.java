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
    void throwsUnsupportedWhenProviderIsNull() {
        PlatformCredentialsProvider provider = new PlatformCredentialsProvider(new BillingProperties());

        assertThatThrownBy(() -> provider.getCredentials(null))
                .isInstanceOf(UnsupportedPaymentProviderException.class);
    }
}
