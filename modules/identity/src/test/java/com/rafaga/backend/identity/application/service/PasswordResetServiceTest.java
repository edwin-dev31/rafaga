package com.rafaga.backend.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.identity.application.exception.InvalidResetTokenException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityEmailSender;
import com.rafaga.backend.identity.application.port.IdentityUserSummary;
import com.rafaga.backend.identity.application.port.PasswordResetTokenStore;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import com.rafaga.backend.identity.infrastructure.resend.PasswordResetEmailTemplateRenderer;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PasswordResetServiceTest {
    private AuthenticationPort authPort;
    private PasswordResetTokenStore tokenStore;
    private IdentityEmailSender emailSender;
    private PasswordResetEmailTemplateRenderer renderer;
    private PasswordResetProperties properties;
    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        authPort = mock(AuthenticationPort.class);
        tokenStore = mock(PasswordResetTokenStore.class);
        emailSender = mock(IdentityEmailSender.class);
        renderer = new PasswordResetEmailTemplateRenderer();
        properties = new PasswordResetProperties();
        service = new PasswordResetService(authPort, tokenStore, emailSender, renderer, properties);
    }

    @Test
    void requestPasswordResetStoresHashedTokenWith15MinTtlAndSendsHtmlEmail() {
        when(authPort.findUserByEmail("ana@rafaga.app"))
                .thenReturn(Optional.of(new IdentityUserSummary("kc-1", "ana", "Ana", "Pérez", "ana@rafaga.app", true)));

        service.requestPasswordReset("  ANA@RAFAGA.APP ");

        ArgumentCaptor<String> hashCaptor = ArgumentCaptor.forClass(String.class);
        verify(tokenStore).save(eq("kc-1"), hashCaptor.capture(), eq(Duration.ofMinutes(15)));
        assertThat(hashCaptor.getValue()).hasSize(64);

        ArgumentCaptor<IdentityEmailSender.IdentityEmailMessage> msgCaptor =
                ArgumentCaptor.forClass(IdentityEmailSender.IdentityEmailMessage.class);
        verify(emailSender).send(msgCaptor.capture());

        IdentityEmailSender.IdentityEmailMessage sent = msgCaptor.getValue();
        assertThat(sent.from()).isEqualTo("Ráfaga <noreply@rafaga.app>");
        assertThat(sent.replyTo()).isEqualTo("soporte@rafaga.app");
        assertThat(sent.to()).isEqualTo("ana@rafaga.app");
        assertThat(sent.htmlBody()).contains("cid:logo-email", "Ana", "15 minutos", "restablecer-contrasena?token=");
        assertThat(sent.textBody()).contains("Ana", "15 minutos", "restablecer-contrasena?token=");
    }

    @Test
    void requestPasswordResetSilentlyIgnoresUnknownOrDisabledUsers() {
        when(authPort.findUserByEmail("missing@rafaga.app")).thenReturn(Optional.empty());
        when(authPort.findUserByEmail("disabled@rafaga.app"))
                .thenReturn(Optional.of(new IdentityUserSummary("kc-2", "dis", "Dis", "User", "disabled@rafaga.app", false)));

        service.requestPasswordReset("missing@rafaga.app");
        service.requestPasswordReset("disabled@rafaga.app");

        verify(tokenStore, never()).save(any(), any(), any());
        verify(emailSender, never()).send(any());
    }

    @Test
    void resetPasswordConsumesTokenUpdatesKeycloakAndRevokesSessions() {
        String rawToken = "valid-raw-token";
        String expectedHash = PasswordResetService.sha256Hex(rawToken);
        when(tokenStore.consumeKeycloakId(expectedHash)).thenReturn(Optional.of("kc-1"));

        service.resetPassword(rawToken, "NewStrongPass123!");

        verify(authPort).updatePassword("kc-1", "NewStrongPass123!", false);
        verify(authPort).revokeUserSessions("kc-1");
    }

    @Test
    void resetPasswordRejectsInvalidOrExpiredToken() {
        when(tokenStore.consumeKeycloakId(any())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.resetPassword("expired-token", "NewStrongPass123!"))
                .isInstanceOf(InvalidResetTokenException.class);
        verify(authPort, never()).updatePassword(any(), any(), eq(false));
    }

    @Test
    void resetPasswordRejectsShortPassword() {
        assertThatThrownBy(() -> service.resetPassword("some-token", "short"))
                .isInstanceOf(PasswordPolicyViolationException.class);
        verify(tokenStore, never()).consumeKeycloakId(any());
    }
}
