package com.rafaga.backend.billing.domain.exception;

import java.util.Objects;

public class BillingException extends RuntimeException {

    private final BillingErrorCode errorCode;

    public BillingException(BillingErrorCode errorCode, String message) {
        super(message);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public BillingException(BillingErrorCode errorCode, String message, Throwable cause) {
        super(message, cause);
        this.errorCode = Objects.requireNonNull(errorCode, "errorCode must not be null");
    }

    public BillingErrorCode getErrorCode() {
        return errorCode;
    }
}
