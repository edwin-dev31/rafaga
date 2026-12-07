package com.rafaga.backend.identity.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.identity.application.exception.InvalidResetTokenException;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.service.user.PasswordResetService;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.infrastructure.config.AuthCookieProperties;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import jakarta.servlet.http.Cookie;
import java.time.Duration;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class AuthenticationControllerUnitTest {
    private UserService userService;
    private PasswordResetService passwordResetService;
    private AuthCookieProperties cookieProperties;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        userService = mock(UserService.class);
        passwordResetService = mock(PasswordResetService.class);
        cookieProperties = new AuthCookieProperties();
        cookieProperties.setName("rafaga_refresh_token");
        cookieProperties.setSecure(true);
        cookieProperties.setSameSite("Lax");
        cookieProperties.setPath("/api/public/auth");
        cookieProperties.setMaxAge(Duration.ofDays(30));

        AuthenticationController controller =
                new AuthenticationController(userService, passwordResetService, cookieProperties);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new IdentityExceptionHandler())
                .build();
    }

    @Test
    void loginSetsHttpOnlyRefreshCookie() throws Exception {
        when(userService.authenticateUser("ana", "Secret123!"))
                .thenReturn(new AuthenticationTokens("acc-1", "ref-1", "Bearer", 300));

        mvc.perform(post("/api/public/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ana\",\"password\":\"Secret123!\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("acc-1"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        Matchers.allOf(
                                Matchers.containsString("rafaga_refresh_token=ref-1"),
                                Matchers.containsString("HttpOnly"),
                                Matchers.containsString("Secure"),
                                Matchers.containsString("SameSite=Lax"))));
    }

    @Test
    void refreshReadsTokenFromCookieWhenBodyOmitted() throws Exception {
        when(userService.refreshSession("cookie-ref"))
                .thenReturn(new AuthenticationTokens("acc-2", "ref-2", "Bearer", 300));

        mvc.perform(post("/api/public/auth/refresh")
                        .cookie(new Cookie("rafaga_refresh_token", "cookie-ref")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").value("acc-2"))
                .andExpect(header().string(HttpHeaders.SET_COOKIE, Matchers.containsString("rafaga_refresh_token=ref-2")));
    }

    @Test
    void refreshReturnsUnauthorizedWhenNeitherBodyNorCookiePresent() throws Exception {
        mvc.perform(post("/api/public/auth/refresh"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("INVALID_CREDENTIALS"));
    }

    @Test
    void logoutClearsCookieAndRevokesSession() throws Exception {
        mvc.perform(post("/api/public/auth/logout")
                        .cookie(new Cookie("rafaga_refresh_token", "cookie-ref")))
                .andExpect(status().isNoContent())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, Matchers.containsString("Max-Age=0")));

        verify(userService).logoutSession("cookie-ref");
    }

    @Test
    void forgotPasswordReturnsAcceptedAndDelegatesToService() throws Exception {
        mvc.perform(post("/api/public/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"ana@rafaga.app\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.message").isNotEmpty());

        verify(passwordResetService).requestPasswordReset("ana@rafaga.app");
    }

    @Test
    void resetPasswordReturnsNoContentOnSuccess() throws Exception {
        mvc.perform(post("/api/public/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"tok-123\",\"newPassword\":\"StrongPass123!\"}"))
                .andExpect(status().isNoContent());

        verify(passwordResetService).resetPassword("tok-123", "StrongPass123!");
    }

    @Test
    void resetPasswordReturnsBadRequestWhenTokenInvalid() throws Exception {
        doThrow(new InvalidResetTokenException("Invalid or expired"))
                .when(passwordResetService).resetPassword(any(), any());

        mvc.perform(post("/api/public/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"bad\",\"newPassword\":\"StrongPass123!\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_OR_EXPIRED_RESET_TOKEN"));
    }

    @Test
    void propertiesExposeConfiguredValuesAndDefaults() {
        PasswordResetProperties resetProps = new PasswordResetProperties();
        resetProps.setTtl(Duration.ZERO);
        assertThat(resetProps.getTtl()).isEqualTo(Duration.ofMinutes(15));
        resetProps.setTtl(Duration.ofMinutes(20));
        resetProps.setFrom("Ráfaga <noreply@rafaga.app>");
        resetProps.setReplyTo("soporte@rafaga.app");
        resetProps.setResetBaseUrl("https://dashboard.rafaga.app/restablecer-contrasena");
        resetProps.setResendBaseUrl("https://api.resend.com");
        resetProps.setResendApiKey("rk-test");
        resetProps.setConnectTimeout(Duration.ofSeconds(3));
        resetProps.setReadTimeout(Duration.ofSeconds(8));

        assertThat(resetProps.getTtl()).isEqualTo(Duration.ofMinutes(20));
        assertThat(resetProps.getFrom()).isEqualTo("Ráfaga <noreply@rafaga.app>");
        assertThat(resetProps.getReplyTo()).isEqualTo("soporte@rafaga.app");
        assertThat(resetProps.getResetBaseUrl()).contains("restablecer-contrasena");
        assertThat(resetProps.getResendBaseUrl()).isEqualTo("https://api.resend.com");
        assertThat(resetProps.getResendApiKey()).isEqualTo("rk-test");
        assertThat(resetProps.getConnectTimeout()).isEqualTo(Duration.ofSeconds(3));
        assertThat(resetProps.getReadTimeout()).isEqualTo(Duration.ofSeconds(8));

        assertThat(cookieProperties.getName()).isEqualTo("rafaga_refresh_token");
        assertThat(cookieProperties.isSecure()).isTrue();
        assertThat(cookieProperties.getSameSite()).isEqualTo("Lax");
        assertThat(cookieProperties.getPath()).isEqualTo("/api/public/auth");
        assertThat(cookieProperties.getMaxAge()).isEqualTo(Duration.ofDays(30));
    }
}
