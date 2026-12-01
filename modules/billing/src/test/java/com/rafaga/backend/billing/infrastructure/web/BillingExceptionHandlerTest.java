package com.rafaga.backend.billing.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class BillingExceptionHandlerTest {
    private final BillingExceptionHandler handler = new BillingExceptionHandler();

    @Test
    void mapsBillingAndValidationExceptions() {
        ResponseEntity<Map<String, Object>> billed = handler.handleBillingException(
                new BillingException(BillingErrorCode.BILLING_PROFILE_NOT_FOUND, "missing"));
        assertThat(billed.getStatusCode().value()).isEqualTo(404);
        assertThat(billed.getBody()).containsEntry("code", "BILLING_PROFILE_NOT_FOUND")
                .containsEntry("message", "missing");

        ResponseEntity<Map<String, Object>> nullMsg = handler.handleBillingException(
                new BillingException(BillingErrorCode.BILLING_SETTINGS_INVALID, null));
        assertThat(nullMsg.getBody()).containsEntry("message", "");

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "amount", "must be positive")));
        ResponseEntity<Map<String, Object>> val = handler.handleValidation(valEx);
        assertThat(val.getStatusCode().value()).isEqualTo(400);
        assertThat(val.getBody()).containsEntry("message", "amount: must be positive");

        when(binding.getFieldErrors()).thenReturn(List.of());
        ResponseEntity<Map<String, Object>> emptyVal = handler.handleValidation(valEx);
        assertThat(emptyVal.getBody()).containsEntry("message", "Invalid request payload");
    }
}
