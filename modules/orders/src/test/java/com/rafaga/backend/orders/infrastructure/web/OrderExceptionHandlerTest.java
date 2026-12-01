package com.rafaga.backend.orders.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.inventory.domain.exception.InsufficientStockException;
import com.rafaga.backend.orders.application.exception.OrderConflictException;
import com.rafaga.backend.orders.application.exception.OrderNotFoundException;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class OrderExceptionHandlerTest {
    private final OrderExceptionHandler handler = new OrderExceptionHandler();

    @Test
    void mapsAllOrderExceptions() {
        UUID id = UUID.randomUUID();
        ResponseEntity<ApiError> nf = handler.notFound(new OrderNotFoundException(id));
        assertThat(nf.getStatusCode().value()).isEqualTo(404);
        assertThat(nf.getBody().code()).isEqualTo("RESOURCE_NOT_FOUND");

        ResponseEntity<ApiError> conflict = handler.conflict(new OrderConflictException("conflict"));
        assertThat(conflict.getStatusCode().value()).isEqualTo(409);
        assertThat(conflict.getBody().code()).isEqualTo("ORDER_CONFLICT");

        ResponseEntity<ApiError> stock = handler.conflict(new InsufficientStockException("insufficient stock"));
        assertThat(stock.getStatusCode().value()).isEqualTo(409);
        assertThat(stock.getBody().code()).isEqualTo("INSUFFICIENT_STOCK");

        ResponseEntity<ApiError> inv = handler.invalid(new IllegalArgumentException("bad"));
        assertThat(inv.getStatusCode().value()).isEqualTo(400);
        assertThat(inv.getBody().code()).isEqualTo("INVALID_ARGUMENT");

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "items", "not empty")));
        ResponseEntity<ApiError> val = handler.validation(valEx);
        assertThat(val.getStatusCode().value()).isEqualTo(400);
        assertThat(val.getBody().fields()).containsEntry("items", "not empty");
    }
}
