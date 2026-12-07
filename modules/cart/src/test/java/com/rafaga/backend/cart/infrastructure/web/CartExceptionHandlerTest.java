package com.rafaga.backend.cart.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.cart.application.exception.CartConflictException;
import com.rafaga.backend.cart.application.exception.CartNotFoundException;
import com.rafaga.backend.common.application.ApiError;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class CartExceptionHandlerTest {
    private final CartExceptionHandler handler = new CartExceptionHandler();

    @Test
    void mapsAllCartExceptions() {
        ResponseEntity<ApiError> nf = handler.notFound(new CartNotFoundException(UUID.randomUUID()));
        assertThat(nf.getStatusCode().value()).isEqualTo(404);
        assertThat(nf.getBody().code()).isEqualTo("RESOURCE_NOT_FOUND");

        ResponseEntity<ApiError> conf = handler.conflict(new CartConflictException("already checked out"));
        assertThat(conf.getStatusCode().value()).isEqualTo(409);
        assertThat(conf.getBody().code()).isEqualTo("CART_CONFLICT");

        ResponseEntity<ApiError> dataConf = handler.dataConflict(new DataIntegrityViolationException("dup"));
        assertThat(dataConf.getStatusCode().value()).isEqualTo(409);
        assertThat(dataConf.getBody().code()).isEqualTo("DATA_CONFLICT");

        ResponseEntity<ApiError> inv = handler.invalid(new IllegalArgumentException("bad"));
        assertThat(inv.getStatusCode().value()).isEqualTo(400);
        assertThat(inv.getBody().code()).isEqualTo("INVALID_ARGUMENT");

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "qty", "positive")));
        ResponseEntity<ApiError> val = handler.validation(valEx);
        assertThat(val.getStatusCode().value()).isEqualTo(400);
        assertThat(val.getBody().fields()).containsEntry("qty", "positive");

        ResponseEntity<ApiError> unreadable = handler.unreadableBody(mock(HttpMessageNotReadableException.class));
        assertThat(unreadable.getStatusCode().value()).isEqualTo(400);
        assertThat(unreadable.getBody().code()).isEqualTo("INVALID_REQUEST");
    }
}
