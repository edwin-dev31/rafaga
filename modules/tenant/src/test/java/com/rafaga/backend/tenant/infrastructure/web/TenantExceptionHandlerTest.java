package com.rafaga.backend.tenant.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.exception.TenantNotFoundException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class TenantExceptionHandlerTest {
    private final TenantExceptionHandler handler = new TenantExceptionHandler();

    @Test
    void mapsAllTenantExceptionsToApiErrors() {
        ApiError notFound = handler.tenantNotFound(new TenantNotFoundException("acme"));
        assertThat(notFound.code()).isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(notFound.message()).contains("acme");

        TenantLimitExceededException limitEx = new TenantLimitExceededException("products", 100, 100);
        ApiError limit = handler.limitExceeded(limitEx);
        assertThat(limit.code()).isEqualTo("PLAN_LIMIT_EXCEEDED");
        assertThat(limitEx.getResource()).isEqualTo("products");
        assertThat(limitEx.getLimit()).isEqualTo(100);
        assertThat(limitEx.getCurrent()).isEqualTo(100);

        ApiError badRequest = handler.badRequest(new IllegalArgumentException("invalid domain"));
        assertThat(badRequest.code()).isEqualTo("INVALID_ARGUMENT");
        assertThat(badRequest.message()).isEqualTo("invalid domain");

        ApiError conflict = handler.conflict(new IllegalStateException("already active"));
        assertThat(conflict.code()).isEqualTo("TENANT_CONFLICT");
        assertThat(conflict.message()).isEqualTo("already active");

        MethodArgumentNotValidException validationEx = mock(MethodArgumentNotValidException.class);
        BindingResult bindingResult = mock(BindingResult.class);
        when(validationEx.getBindingResult()).thenReturn(bindingResult);
        when(bindingResult.getFieldErrors()).thenReturn(List.of(
                new FieldError("req", "domain", "must not be blank")));

        ApiError validation = handler.validationFailed(validationEx);
        assertThat(validation.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(validation.fields()).containsEntry("domain", "must not be blank");
    }
}
