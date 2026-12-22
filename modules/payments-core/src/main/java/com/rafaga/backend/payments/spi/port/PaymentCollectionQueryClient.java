package com.rafaga.backend.payments.spi.port;

import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentProvider;

public interface PaymentCollectionQueryClient {

    PaymentProvider provider();

    PaymentCollectionStatus getCollection(PaymentGatewayCredentials credentials, String reference);
}
