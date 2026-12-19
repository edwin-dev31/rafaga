package com.rafaga.backend.identity.application.service.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.InvalidResetTokenException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityEmailSender;
import com.rafaga.backend.identity.application.port.IdentityUserSummary;
import com.rafaga.backend.identity.application.port.PasswordResetTokenStore;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import com.rafaga.backend.identity.infrastructure.resend.PasswordResetEmailTemplateRenderer;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class PasswordResetServiceTest {
    private AuthenticationPort authPort;
    private PasswordResetTokenStore tokenStore;
    private IdentityEmailSender emailSender;
    private PasswordResetEmailTemplateRenderer renderer;
    private PasswordResetProperties properties;
    private TenantRegistry tenantRegistry;
    private PasswordResetService service;

    @BeforeEach
    void setUp() {
        authPort = mock(AuthenticationPort.class);
        tokenStore = mock(PasswordResetTokenStore.class);
        emailSender = mock(IdentityEmailSender.class);
        renderer = new PasswordResetEmailTemplateRenderer();
        properties = new PasswordResetProperties();
        tenantRegistry = mock(TenantRegistry.class);
        service = new PasswordResetService(authPort, tokenStore, emailSender, renderer, properties, tenantRegistry);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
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

    @Test
    void customerResetUsesStorefrontDomainInsteadOfAdminDashboard() {
        TenantContext.setCurrentTenantId("tenant-alfa");
        when(authPort.findUserByEmail("comprador@alfa.test"))
                .thenReturn(Optional.of(new IdentityUserSummary(
                        "kc-cust-1", "comprador", "Carlos", "Ríos", "comprador@alfa.test", true, "tenant-alfa")));
        when(authPort.getUserRoles("kc-cust-1")).thenReturn(List.of(UserRole.CUSTOMER));
        when(tenantRegistry.findById("tenant-alfa")).thenReturn(Optional.of(new TenantConfig(
                "tenant-alfa", "Tienda Alfa", List.of("tienda-alfa.com"), DeploymentMode.SHARED_DB,
                null, "pro", TenantStatus.ACTIVE, Map.of())));

        service.requestPasswordReset("comprador@alfa.test");

        ArgumentCaptor<IdentityEmailSender.IdentityEmailMessage> msgCaptor =
                ArgumentCaptor.forClass(IdentityEmailSender.IdentityEmailMessage.class);
        verify(emailSender).send(msgCaptor.capture());
        assertThat(msgCaptor.getValue().subject()).isEqualTo("Restablece tu contraseña - Tienda Alfa");
        assertThat(msgCaptor.getValue().htmlBody()).contains("Tienda Alfa");
        assertThat(msgCaptor.getValue().textBody())
                .contains("Tienda Alfa")
                .contains("https://tienda-alfa.com/restablecer-contrasena?token=")
                .doesNotContain("dashboard.rafaga.app");
    }

    @Test
    void storeManagerResetUsesAdminDashboardUrl() {
        TenantContext.setCurrentTenantId("tenant-alfa");
        when(authPort.findUserByEmail("manager@alfa.test"))
                .thenReturn(Optional.of(new IdentityUserSummary(
                        "kc-mgr-1", "manager", "Ana", "Gómez", "manager@alfa.test", true, "tenant-alfa")));
        when(authPort.getUserRoles("kc-mgr-1")).thenReturn(List.of(UserRole.STORE_MANAGER));

        service.requestPasswordReset("manager@alfa.test");

        ArgumentCaptor<IdentityEmailSender.IdentityEmailMessage> msgCaptor =
                ArgumentCaptor.forClass(IdentityEmailSender.IdentityEmailMessage.class);
        verify(emailSender).send(msgCaptor.capture());
        assertThat(msgCaptor.getValue().textBody())
                .contains("https://dashboard.rafaga.app/restablecer-contrasena?token=");
    }

    @Test
    void ignoresCrossTenantAndInactiveStoreCustomerResetRequests() {
        TenantContext.setCurrentTenantId("tenant-alfa");

        // User belongs to another store -> silently ignored
        when(authPort.findUserByEmail("other@beta.test"))
                .thenReturn(Optional.of(new IdentityUserSummary(
                        "kc-other", "other", "Other", "User", "other@beta.test", true, "tenant-beta")));
        service.requestPasswordReset("other@beta.test");

        // Platform SUPER_ADMIN (tenantId = null) requested from a store domain -> silently ignored
        when(authPort.findUserByEmail("owner@rafaga.app"))
                .thenReturn(Optional.of(new IdentityUserSummary(
                        "kc-sa", "owner", "Platform", "Admin", "owner@rafaga.app", true, null)));
        service.requestPasswordReset("owner@rafaga.app");

        // Customer whose store is inactive -> silently ignored (never falls back to admin dashboard)
        when(authPort.findUserByEmail("cust@inactive.test"))
                .thenReturn(Optional.of(new IdentityUserSummary(
                        "kc-cust-inactive", "cust", "Cust", "Inactive", "cust@inactive.test", true, "tenant-alfa")));
        when(authPort.getUserRoles("kc-cust-inactive")).thenReturn(List.of(UserRole.CUSTOMER));
        when(tenantRegistry.findById("tenant-alfa")).thenReturn(Optional.of(new TenantConfig(
                "tenant-alfa", "Tienda Alfa", List.of("tienda-alfa.com"), DeploymentMode.SHARED_DB,
                null, "pro", TenantStatus.SUSPENDED, Map.of())));
        service.requestPasswordReset("cust@inactive.test");

        verify(tokenStore, never()).save(any(), any(), any());
        verify(emailSender, never()).send(any());
    }
}
