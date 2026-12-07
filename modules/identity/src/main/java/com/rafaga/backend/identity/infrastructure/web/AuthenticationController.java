package com.rafaga.backend.identity.infrastructure.web;

import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.application.service.user.PasswordResetService;
import com.rafaga.backend.identity.application.service.UserProfile;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.infrastructure.config.AuthCookieProperties;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/public/auth")
public class AuthenticationController {
    private static final String RECOVERY_ACCEPTED_MESSAGE =
            "Si el correo existe, recibirás instrucciones para restablecer tu contraseña.";

    private final UserService userService;
    private final PasswordResetService passwordResetService;
    private final AuthCookieProperties cookieProperties;

    public AuthenticationController(UserService userService) {
        this(userService, null, new AuthCookieProperties());
    }

    @Autowired
    public AuthenticationController(
            UserService userService,
            ObjectProvider<PasswordResetService> passwordResetServiceProvider,
            ObjectProvider<AuthCookieProperties> cookiePropertiesProvider) {
        this(
                userService,
                passwordResetServiceProvider.getIfAvailable(),
                cookiePropertiesProvider.getIfAvailable(AuthCookieProperties::new));
    }

    AuthenticationController(
            UserService userService,
            PasswordResetService passwordResetService,
            AuthCookieProperties cookieProperties) {
        this.userService = userService;
        this.passwordResetService = passwordResetService;
        this.cookieProperties = cookieProperties == null ? new AuthCookieProperties() : cookieProperties;
    }

    @PostMapping("/login")
    public TokenResponse login(
            @Valid @RequestBody LoginRequest request,
            HttpServletResponse response) {
        AuthenticationTokens tokens = userService.authenticateUser(request.username(), request.password());
        writeRefreshCookie(response, tokens.refreshToken());
        return TokenResponse.from(tokens);
    }

    @PostMapping("/refresh")
    public TokenResponse refresh(
            @RequestBody(required = false) RefreshTokenRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String refreshToken = resolveRefreshToken(request, httpRequest);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new InvalidCredentialsException();
        }
        AuthenticationTokens tokens = userService.refreshSession(refreshToken);
        writeRefreshCookie(httpResponse, tokens.refreshToken());
        return TokenResponse.from(tokens);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(
            @RequestBody(required = false) RefreshTokenRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse) {
        String refreshToken = resolveRefreshToken(request, httpRequest);
        clearRefreshCookie(httpResponse);
        if (refreshToken != null && !refreshToken.isBlank()) {
            userService.logoutSession(refreshToken);
        }
    }

    @PostMapping("/forgot-password")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public ForgotPasswordResponse forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        if (passwordResetService != null) {
            passwordResetService.requestPasswordReset(request.email());
        }
        return new ForgotPasswordResponse(RECOVERY_ACCEPTED_MESSAGE);
    }

    @PostMapping("/reset-password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        if (passwordResetService == null) {
            throw new IllegalStateException("Password reset service is not configured");
        }
        passwordResetService.resetPassword(request.token(), request.newPassword());
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse register(
            @RequestHeader(name = "X-Registration-Token", required = false) String registrationToken,
            @Valid @RequestBody RegistrationRequest request) {
        return UserResponse.from(userService.registerUser(
                registrationToken,
                new UserRegistration(
                        request.username(),
                        request.firstName(),
                        request.lastName(),
                        request.email(),
                        request.password())));
    }

    private String resolveRefreshToken(RefreshTokenRequest request, HttpServletRequest httpRequest) {
        if (request != null && request.refreshToken() != null && !request.refreshToken().isBlank()) {
            return request.refreshToken();
        }
        if (httpRequest == null || httpRequest.getCookies() == null) {
            return null;
        }
        String cookieName = cookieProperties.getName();
        for (Cookie cookie : httpRequest.getCookies()) {
            if (cookieName.equals(cookie.getName()) && cookie.getValue() != null && !cookie.getValue().isBlank()) {
                return cookie.getValue();
            }
        }
        return null;
    }

    private void writeRefreshCookie(HttpServletResponse response, String refreshToken) {
        if (response == null || refreshToken == null || refreshToken.isBlank()) {
            return;
        }
        ResponseCookie cookie = ResponseCookie.from(cookieProperties.getName(), refreshToken)
                .httpOnly(true)
                .secure(cookieProperties.isSecure())
                .sameSite(cookieProperties.getSameSite())
                .path(cookieProperties.getPath())
                .maxAge(cookieProperties.getMaxAge())
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        if (response == null) {
            return;
        }
        ResponseCookie cookie = ResponseCookie.from(cookieProperties.getName(), "")
                .httpOnly(true)
                .secure(cookieProperties.isSecure())
                .sameSite(cookieProperties.getSameSite())
                .path(cookieProperties.getPath())
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {
    }

    public record RefreshTokenRequest(String refreshToken) {
    }

    public record ForgotPasswordRequest(@NotBlank @Email String email) {
    }

    public record ForgotPasswordResponse(String message) {
    }

    public record ResetPasswordRequest(
            @NotBlank String token,
            @NotBlank @Size(min = 8, max = 128) String newPassword) {
    }

    public record RegistrationRequest(
            @NotBlank String username,
            @NotBlank String firstName,
            @NotBlank String lastName,
            @Email @NotBlank String email,
            @NotBlank String password) {
    }

    public record TokenResponse(String accessToken, String refreshToken, String tokenType, long expiresInSeconds) {
        static TokenResponse from(AuthenticationTokens tokens) {
            return new TokenResponse(
                    tokens.accessToken(),
                    tokens.refreshToken(),
                    tokens.tokenType(),
                    tokens.expiresInSeconds());
        }
    }

    public record UserResponse(String id, String username, String email) {
        static UserResponse from(UserProfile user) {
            return new UserResponse(user.id().toString(), user.username(), user.email());
        }
    }
}
