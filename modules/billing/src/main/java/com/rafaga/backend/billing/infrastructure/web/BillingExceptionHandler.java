package com.rafaga.backend.billing.infrastructure.web;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import java.time.Instant;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice(basePackages = "com.rafaga.backend.billing.infrastructure.web")
public class BillingExceptionHandler {

    @ExceptionHandler(BillingException.class)
    public ResponseEntity<Map<String, Object>> handleBillingException(BillingException ex) {
        BillingErrorCode code = ex.getErrorCode();
        return ResponseEntity.status(code.httpStatus())
                .body(errorBody(code.name(), ex.getMessage()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getField() + ": " + err.getDefaultMessage())
                .orElse("Invalid request payload");
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(errorBody(BillingErrorCode.BILLING_SETTINGS_INVALID.name(), message));
    }

    private static Map<String, Object> errorBody(String code, String message) {
        return Map.of(
                "code", code,
                "message", message == null ? "" : message,
                "timestamp", Instant.now().toString());
    }
}
