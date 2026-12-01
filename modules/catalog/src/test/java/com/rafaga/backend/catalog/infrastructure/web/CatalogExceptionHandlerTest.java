package com.rafaga.backend.catalog.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.catalog.application.exception.CatalogConflictException;
import com.rafaga.backend.catalog.application.exception.CatalogNotFoundException;
import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class CatalogExceptionHandlerTest {
    private final CatalogExceptionHandler handler = new CatalogExceptionHandler();

    @Test
    void mapsAllCatalogExceptions() {
        UUID id = UUID.randomUUID();
        assertThat(handler.notFound(new CatalogNotFoundException("Product", id)).code())
                .isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(handler.conflict(new CatalogConflictException("dup")).code())
                .isEqualTo("CATALOG_CONFLICT");
        assertThat(handler.dataConflict(new DataIntegrityViolationException("fk")).code())
                .isEqualTo("DATA_CONFLICT");
        assertThat(handler.planLimitExceeded(new TenantLimitExceededException("products", 100, 100)).code())
                .isEqualTo("PLAN_LIMIT_EXCEEDED");
        assertThat(handler.invalidRequest(new IllegalArgumentException("bad")).code())
                .isEqualTo("INVALID_ARGUMENT");

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "name", "required")));
        ApiError err = handler.validationFailed(valEx);
        assertThat(err.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(err.fields()).containsEntry("name", "required");
    }
}
