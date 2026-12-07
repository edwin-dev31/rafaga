package com.rafaga.backend.identity.application.service.user;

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

    @Test
    void requestPasswordResetHandlesBlankEmailLookupFailureEmailFailureAndDisplayNameFallbacks() {
        service.requestPasswordReset(null);
        service.requestPasswordReset("   ");
        verify(authPort, never()).findUserByEmail(any());

        // Lookup throws runtime exception -> silently swallowed
        when(authPort.findUserByEmail("err@rafaga.app")).thenThrow(new RuntimeException("kc down"));
        service.requestPasswordReset("err@rafaga.app");
        verify(tokenStore, never()).save(any(), any(), any());

        // Fallback displayName to username + resetBaseUrl with existing '?'
        properties.setResetBaseUrl("https://dashbord.rafaga.app/reset?src=email");
        when(authPort.findUserByEmail("user1@rafaga.app"))
                .thenReturn(Optional.of(new IdentityUserSummary("kc-3", "jdoe", "  ", "", "user1@rafaga.app", true)));
        service.requestPasswordReset("user1@rafaga.app");

        ArgumentCaptor<IdentityEmailSender.IdentityEmailMessage> msgCaptor =
                ArgumentCaptor.forClass(IdentityEmailSender.IdentityEmailMessage.class);
        verify(emailSender).send(msgCaptor.capture());
        assertThat(msgCaptor.getValue().htmlBody()).contains("jdoe", "src=email&amp;token=");
        assertThat(msgCaptor.getValue().textBody()).contains("jdoe", "src=email&token=");

        // Fallback displayName to "usuario" + email send failure swallowed
        when(authPort.findUserByEmail("user2@rafaga.app"))
                .thenReturn(Optional.of(new IdentityUserSummary("kc-4", " ", null, null, "user2@rafaga.app", true)));
        org.mockito.Mockito.doThrow(new RuntimeException("smtp fail")).when(emailSender).send(any());
        service.requestPasswordReset("user2@rafaga.app");
    }

    @Test
    void resetPasswordValidatesBlankTokenTooLongPasswordAndSwallowsSessionRevokeFailure() {
        assertThatThrownBy(() -> service.resetPassword(null, "ValidPass123!"))
                .isInstanceOf(InvalidResetTokenException.class);
        assertThatThrownBy(() -> service.resetPassword("   ", "ValidPass123!"))
                .isInstanceOf(InvalidResetTokenException.class);
        assertThatThrownBy(() -> service.resetPassword("tok", null))
                .isInstanceOf(PasswordPolicyViolationException.class);
        assertThatThrownBy(() -> service.resetPassword("tok", "   "))
                .isInstanceOf(PasswordPolicyViolationException.class);
        assertThatThrownBy(() -> service.resetPassword("tok", "a".repeat(129)))
                .isInstanceOf(PasswordPolicyViolationException.class);

        String rawToken = "revoke-fail-token";
        when(tokenStore.consumeKeycloakId(PasswordResetService.sha256Hex(rawToken))).thenReturn(Optional.of("kc-9"));
        org.mockito.Mockito.doThrow(new RuntimeException("revoke failed")).when(authPort).revokeUserSessions("kc-9");

        service.resetPassword(" " + rawToken + " ", "ValidPass123!");
        verify(authPort).updatePassword("kc-9", "ValidPass123!", false);
        verify(authPort).revokeUserSessions("kc-9");
    }
}
