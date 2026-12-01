package com.rafaga.backend.identity.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.exception.InvalidRegistrationTokenException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UnauthenticatedUserException;
import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;

class IdentityExceptionHandlerTest {
    private final IdentityExceptionHandler handler = new IdentityExceptionHandler();

    @Test
    void mapsAllIdentityExceptionsAndRethrowsSpringSecurityExceptions() {
        assertThat(handler.resourceNotFound(new IdentityResourceNotFoundException("User", "u1")).code())
                .isEqualTo("RESOURCE_NOT_FOUND");
        assertThat(handler.unauthenticatedUser(new UnauthenticatedUserException()).code())
                .isEqualTo("UNAUTHENTICATED");
        assertThat(handler.invalidRegistrationToken(new InvalidRegistrationTokenException()).code())
                .isEqualTo("FORBIDDEN");
        assertThat(handler.invalidCredentials(new InvalidCredentialsException()).code())
                .isEqualTo("INVALID_CREDENTIALS");
        assertThat(handler.passwordPolicyViolation(new PasswordPolicyViolationException("weak")).code())
                .isEqualTo("BAD_REQUEST");
        assertThat(handler.userAlreadyExists(new UserAlreadyExistsException("exists")).code())
                .isEqualTo("CONFLICT");
        assertThat(handler.planLimitExceeded(new TenantLimitExceededException("users", 5, 5)).code())
                .isEqualTo("PLAN_LIMIT_EXCEEDED");
        assertThat(handler.identityProviderUnavailable(new IdentityProviderUnavailableException("down")).code())
                .isEqualTo("IDENTITY_PROVIDER_UNAVAILABLE");
        assertThat(handler.unexpectedError(new RuntimeException("boom")).code())
                .isEqualTo("INTERNAL_ERROR");

        assertThatThrownBy(() -> handler.unexpectedError(new AccessDeniedException("denied")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> handler.unexpectedError(new BadCredentialsException("bad")))
                .isInstanceOf(BadCredentialsException.class);

        MethodArgumentNotValidException valEx = mock(MethodArgumentNotValidException.class);
        BindingResult binding = mock(BindingResult.class);
        when(valEx.getBindingResult()).thenReturn(binding);
        when(binding.getFieldErrors()).thenReturn(List.of(new FieldError("req", "email", "invalid")));
        ApiError val = handler.validationFailed(valEx);
        assertThat(val.code()).isEqualTo("VALIDATION_ERROR");
        assertThat(val.fields()).containsEntry("email", "invalid");
    }
}
