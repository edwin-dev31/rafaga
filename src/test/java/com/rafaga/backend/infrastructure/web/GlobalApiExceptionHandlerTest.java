package com.rafaga.backend.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.ApiError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.data.core.PropertyReferenceException;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

class GlobalApiExceptionHandlerTest {
    private final GlobalApiExceptionHandler handler = new GlobalApiExceptionHandler();

    @AfterEach
    void clearMdc() {
        MDC.remove(ApiError.CORRELATION_MDC_KEY);
    }

    @Test
    void formatsAccessDeniedResponseStatusAndDomainErrorsAsApiErrorWithTraceId() {
        MDC.put(ApiError.CORRELATION_MDC_KEY, "trace-global-1");

        var forbidden = handler.accessDenied(new AccessDeniedException("Denied"));
        assertThat(forbidden.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(forbidden.getBody()).isNotNull();
        assertThat(forbidden.getBody().code()).isEqualTo("FORBIDDEN");
        assertThat(forbidden.getBody().traceId()).isEqualTo("trace-global-1");

        var notFound = handler.responseStatus(new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found"));
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody()).isNotNull();
        assertThat(notFound.getBody().message()).isEqualTo("Tenant not found");
        assertThat(notFound.getBody().traceId()).isEqualTo("trace-global-1");

        var badRequest = handler.badRequest(new IllegalArgumentException("Bad input"));
        assertThat(badRequest.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badRequest.getBody()).isNotNull();
        assertThat(badRequest.getBody().code()).isEqualTo("INVALID_ARGUMENT");

        var conflict = handler.conflict(new IllegalStateException("Conflict"));
        assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(conflict.getBody()).isNotNull();
        assertThat(conflict.getBody().code()).isEqualTo("CONFLICT");

        var unreadable = handler.unreadableBody(mock(HttpMessageNotReadableException.class));
        assertThat(unreadable.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(unreadable.getBody()).isNotNull();
        assertThat(unreadable.getBody().code()).isEqualTo("INVALID_REQUEST");

        var invalidSort = mock(PropertyReferenceException.class);
        when(invalidSort.getPropertyName()).thenReturn("badField");
        var sortResp = handler.invalidSortProperty(invalidSort);
        assertThat(sortResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(sortResp.getBody()).isNotNull();
        assertThat(sortResp.getBody().code()).isEqualTo("INVALID_SORT");

        var unsafeSortResp = handler.invalidDataAccessUsage(
                new InvalidDataAccessApiUsageException("Sort expression must only contain property references"));
        assertThat(unsafeSortResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(unsafeSortResp.getBody()).isNotNull();
        assertThat(unsafeSortResp.getBody().code()).isEqualTo("INVALID_SORT");

        var mismatch = mock(MethodArgumentTypeMismatchException.class);
        when(mismatch.getName()).thenReturn("minPrice");
        var mismatchResp = handler.typeMismatch(mismatch);
        assertThat(mismatchResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(mismatchResp.getBody()).isNotNull();
        assertThat(mismatchResp.getBody().code()).isEqualTo("INVALID_PARAMETER");
    }
}
