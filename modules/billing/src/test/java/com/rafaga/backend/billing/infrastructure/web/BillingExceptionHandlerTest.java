package com.rafaga.backend.billing.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.common.application.ApiError;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class BillingExceptionHandlerTest {
    private final BillingExceptionHandler handler = new BillingExceptionHandler();

    @Test
    void mapsBillingAndValidationExceptions() {
        ResponseEntity<ApiError> billed = handler.handleBillingException(
                new BillingException(BillingErrorCode.BILLING_PROFILE_NOT_FOUND, "missing"));
        assertThat(billed.getStatusCode().value()).isEqualTo(404);
        assertThat(billed.getBody().code()).isEqualTo("BILLING_PROFILE_NOT_FOUND");
        assertThat(billed.getBody().message()).isEqualTo("missing");

        ResponseEntity<ApiError> nullMsg = handler.handleBillingException(
                new BillingException(BillingErrorCode.BILLING_SETTINGS_INVALID, null));
        assertThat(nullMsg.getBody().message()).isEmpty();

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "amount", "must be positive")));
        ResponseEntity<ApiError> val = handler.handleValidation(valEx);
        assertThat(val.getStatusCode().value()).isEqualTo(400);
        assertThat(val.getBody().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(val.getBody().message()).isEqualTo("amount: must be positive");
        assertThat(val.getBody().fields()).containsEntry("amount", "must be positive");

        when(binding.getFieldErrors()).thenReturn(List.of());
        ResponseEntity<ApiError> emptyVal = handler.handleValidation(valEx);
        assertThat(emptyVal.getBody().code()).isEqualTo("VALIDATION_ERROR");
        assertThat(emptyVal.getBody().message()).isEqualTo("Invalid request payload");
    }
}
