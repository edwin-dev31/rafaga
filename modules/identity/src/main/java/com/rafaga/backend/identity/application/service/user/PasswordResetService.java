package com.rafaga.backend.identity.application.service.user;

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
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

@Service
public class PasswordResetService {
    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final int TOKEN_BYTE_LENGTH = 32;

    private final AuthenticationPort authenticationPort;
    private final PasswordResetTokenStore tokenStore;
    private final IdentityEmailSender emailSender;
    private final PasswordResetEmailTemplateRenderer templateRenderer;
    private final PasswordResetProperties properties;
    private final TenantRegistry tenantRegistry;

    public PasswordResetService(
            AuthenticationPort authenticationPort,
            PasswordResetTokenStore tokenStore,
            IdentityEmailSender emailSender,
            PasswordResetEmailTemplateRenderer templateRenderer,
            PasswordResetProperties properties) {
        this(authenticationPort, tokenStore, emailSender, templateRenderer, properties, (TenantRegistry) null);
    }

    @Autowired
    public PasswordResetService(
            AuthenticationPort authenticationPort,
            PasswordResetTokenStore tokenStore,
            IdentityEmailSender emailSender,
            PasswordResetEmailTemplateRenderer templateRenderer,
            PasswordResetProperties properties,
            ObjectProvider<TenantRegistry> tenantRegistryProvider) {
        this(
                authenticationPort,
                tokenStore,
                emailSender,
                templateRenderer,
                properties,
                tenantRegistryProvider != null ? tenantRegistryProvider.getIfAvailable() : null);
    }

    PasswordResetService(
            AuthenticationPort authenticationPort,
            PasswordResetTokenStore tokenStore,
            IdentityEmailSender emailSender,
            PasswordResetEmailTemplateRenderer templateRenderer,
            PasswordResetProperties properties,
            TenantRegistry tenantRegistry) {
        this.authenticationPort = authenticationPort;
        this.tokenStore = tokenStore;
        this.emailSender = emailSender;
        this.templateRenderer = templateRenderer;
        this.properties = properties;
        this.tenantRegistry = tenantRegistry;
    }

    public void requestPasswordReset(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            return;
        }
        String normalizedEmail = rawEmail.trim().toLowerCase(Locale.ROOT);
        Optional<IdentityUserSummary> userOpt;
        try {
            userOpt = authenticationPort.findUserByEmail(normalizedEmail);
        } catch (RuntimeException ex) {
            log.warn("event=auth.forgot_password outcome=LOOKUP_FAILED reason={}", ex.getClass().getSimpleName());
            return;
        }

        if (userOpt.isEmpty() || !userOpt.get().enabled()) {
            log.info("event=auth.forgot_password outcome=IGNORED");
            return;
        }

        IdentityUserSummary user = userOpt.get();
        String requestedTenantId = UserRolePolicy.optionalCurrentTenantId();
        if (requestedTenantId != null && !requestedTenantId.equals(user.tenantId())) {
            log.info("event=auth.forgot_password outcome=IGNORED_TENANT_MISMATCH");
            return;
        }

        ResetTarget resetTarget = resolveResetTarget(user, requestedTenantId);
        if (resetTarget == null) {
            log.info("event=auth.forgot_password outcome=IGNORED_UNRESOLVED_DOMAIN");
            return;
        }

        String rawToken = generateToken();
        String tokenHash = sha256Hex(rawToken);
        Duration ttl = properties.getTtl();
        tokenStore.save(user.keycloakId(), tokenHash, ttl);

        String resetUrl = buildResetUrl(resetTarget.baseUrl(), rawToken);
        String displayName = resolveDisplayName(user);
        long expiresMinutes = Math.max(1L, ttl.toMinutes());
        PasswordResetEmailTemplateRenderer.RenderedEmail rendered = templateRenderer.render(
                displayName, resetUrl, expiresMinutes, properties.getReplyTo(), resetTarget.brandName());

        try {
            emailSender.send(new IdentityEmailSender.IdentityEmailMessage(
                    properties.getFrom(),
                    properties.getReplyTo(),
                    user.email(),
                    rendered.subject(),
                    rendered.htmlBody(),
                    rendered.textBody(),
                    "pwd-reset-" + UUID.randomUUID()));
            log.info("event=auth.forgot_password outcome=SENT");
        } catch (RuntimeException ex) {
            log.warn("event=auth.forgot_password outcome=EMAIL_FAILED reason={}", ex.getClass().getSimpleName());
        }
    }

    public void resetPassword(String rawToken, String newPassword) {
        if (rawToken == null || rawToken.isBlank()) {
            throw new InvalidResetTokenException("Invalid or expired password reset token");
        }
        if (newPassword == null || newPassword.isBlank() || newPassword.length() < 8 || newPassword.length() > 128) {
            throw new PasswordPolicyViolationException("Password must be between 8 and 128 characters");
        }

        String tokenHash = sha256Hex(rawToken.trim());
        String keycloakId = tokenStore.consumeKeycloakId(tokenHash)
                .orElseThrow(() -> new InvalidResetTokenException("Invalid or expired password reset token"));

        authenticationPort.updatePassword(keycloakId, newPassword, false);
        try {
            authenticationPort.revokeUserSessions(keycloakId);
        } catch (RuntimeException ex) {
            log.warn("event=auth.reset_password outcome=SESSION_REVOKE_FAILED reason={}",
                    ex.getClass().getSimpleName());
        }
        log.info("event=auth.reset_password outcome=SUCCESS");
    }

    private ResetTarget resolveResetTarget(IdentityUserSummary user, String requestedTenantId) {
        List<UserRole> roles = fetchRolesSafely(user.keycloakId());
        if (isStorefrontCustomer(roles)) {
            String targetTenantId = user.tenantId() != null && !user.tenantId().isBlank()
                    ? user.tenantId()
                    : requestedTenantId;
            return resolveStorefrontResetTarget(targetTenantId);
        }
        return new ResetTarget(properties.getResetBaseUrl(), "Ráfaga");
    }

    private List<UserRole> fetchRolesSafely(String keycloakId) {
        try {
            return UserRolePolicy.safeRoles(authenticationPort.getUserRoles(keycloakId));
        } catch (RuntimeException ex) {
            log.warn("event=auth.forgot_password outcome=ROLE_LOOKUP_FAILED reason={}", ex.getClass().getSimpleName());
            return List.of();
        }
    }

    private static boolean isStorefrontCustomer(List<UserRole> roles) {
        return roles.contains(UserRole.CUSTOMER)
                && !roles.contains(UserRole.STORE_MANAGER)
                && !roles.contains(UserRole.SUPER_ADMIN);
    }

    private ResetTarget resolveStorefrontResetTarget(String tenantId) {
        if (tenantRegistry == null || tenantId == null || tenantId.isBlank()) {
            return null;
        }
        Optional<TenantConfig> tenantOpt = tenantRegistry.findById(tenantId);
        if (tenantOpt.isEmpty() || tenantOpt.get().status() != TenantStatus.ACTIVE) {
            return null;
        }
        TenantConfig tenant = tenantOpt.get();
        return tenant.domains().stream()
                .filter(domain -> domain != null && !domain.isBlank())
                .findFirst()
                .map(domain -> new ResetTarget(
                        "https://" + domain.trim() + normalizedStorefrontPath(properties.getStorefrontResetPath()),
                        tenant.name()))
                .orElse(null);
    }

    private record ResetTarget(String baseUrl, String brandName) {
    }

    private static String normalizedStorefrontPath(String path) {
        if (path == null || path.isBlank()) {
            return "/restablecer-contrasena";
        }
        String trimmed = path.trim();
        return trimmed.startsWith("/") ? trimmed : "/" + trimmed;
    }

    private String buildResetUrl(String base, String rawToken) {
        String separator = base.contains("?") ? "&" : "?";
        return base + separator + "token=" + URLEncoder.encode(rawToken, StandardCharsets.UTF_8);
    }

    private static String resolveDisplayName(IdentityUserSummary user) {
        if (user.firstName() != null && !user.firstName().isBlank()) {
            return user.firstName().trim();
        }
        if (user.username() != null && !user.username().isBlank()) {
            return user.username().trim();
        }
        return "usuario";
    }

    private static String generateToken() {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm not available", ex);
        }
    }
}
