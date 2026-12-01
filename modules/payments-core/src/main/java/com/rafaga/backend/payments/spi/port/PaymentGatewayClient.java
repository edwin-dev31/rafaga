package com.rafaga.backend.payments.spi.port;

import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;

public interface PaymentGatewayClient {

    PaymentProvider provider();

    PaymentLinkResult createPaymentLink(
            PaymentGatewayCredentials credentials,
            CreatePaymentLinkRequest request);
}
