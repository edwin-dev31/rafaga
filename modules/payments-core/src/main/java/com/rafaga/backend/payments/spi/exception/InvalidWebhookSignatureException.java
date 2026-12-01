package com.rafaga.backend.payments.spi.exception;

public class InvalidWebhookSignatureException extends PaymentGatewayException {

    public InvalidWebhookSignatureException(String message) {
        super(message);
    }

    public InvalidWebhookSignatureException(String message, Throwable cause) {
        super(message, cause);
    }
}
