package com.rafaga.backend.payments.spi.exception;

public class UnsupportedPaymentProviderException extends PaymentGatewayException {

    public UnsupportedPaymentProviderException(String message) {
        super(message);
    }
}
