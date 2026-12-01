package com.rafaga.backend.inventory.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.inventory.application.exception.StockNotFoundException;
import com.rafaga.backend.inventory.domain.exception.InsufficientStockException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class StockExceptionHandlerTest {
    private final StockExceptionHandler handler = new StockExceptionHandler();

    @Test
    void mapsAllStockExceptions() {
        UUID id = UUID.randomUUID();
        ResponseEntity<ApiError> nf = handler.notFound(new StockNotFoundException(id.toString()));
        assertThat(nf.getStatusCode().value()).isEqualTo(404);
        assertThat(nf.getBody().code()).isEqualTo("RESOURCE_NOT_FOUND");

        ResponseEntity<ApiError> ins = handler.insufficient(new InsufficientStockException("insufficient stock"));
        assertThat(ins.getStatusCode().value()).isEqualTo(409);
        assertThat(ins.getBody().code()).isEqualTo("INSUFFICIENT_STOCK");

        ResponseEntity<ApiError> inv = handler.invalid(new IllegalArgumentException("bad qty"));
        assertThat(inv.getStatusCode().value()).isEqualTo(400);
        assertThat(inv.getBody().code()).isEqualTo("INVALID_ARGUMENT");

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "quantity", "min 1")));
        ResponseEntity<ApiError> val = handler.validation(valEx);
        assertThat(val.getStatusCode().value()).isEqualTo(400);
        assertThat(val.getBody().fields()).containsEntry("quantity", "min 1");
    }
}
