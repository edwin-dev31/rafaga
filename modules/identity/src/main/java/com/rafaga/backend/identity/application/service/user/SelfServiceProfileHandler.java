package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.identity.application.service.UserProfile;

import com.rafaga.backend.identity.application.exception.CrossTenantAccessException;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UnauthenticatedUserException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import java.time.Clock;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.oauth2.jwt.Jwt;

public final class SelfServiceProfileHandler {
    private static final Logger log = LoggerFactory.getLogger(SelfServiceProfileHandler.class);

    private final AuthenticationPort authenticationPort;
    private final IdentityStore identityStore;
    private final UserProfileSynchronizer synchronizer;
    private final Clock clock;

    public SelfServiceProfileHandler(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            UserProfileSynchronizer synchronizer,
            Clock clock) {
        this.authenticationPort = authenticationPort;
        this.identityStore = identityStore;
        this.synchronizer = synchronizer;
        this.clock = clock;
    }

    public UserProfile getCurrentUser() {
        Jwt jwt = UserRolePolicy.currentJwt();
        String tenantId = UserRolePolicy.optionalCurrentTenantId();
        String firstName = jwt.getClaimAsString("given_name");
        String lastName = jwt.getClaimAsString("family_name");
        List<UserRole> roles = UserRolePolicy.rolesFromJwt(jwt);
        if (tenantId == null || tenantId.isBlank()) {
            return new UserProfile(
                    UserRolePolicy.parseSubjectUuid(jwt.getSubject()),
                    jwt.getClaimAsString("preferred_username"),
                    firstName,
                    lastName,
                    jwt.getClaimAsString("email"),
                    UserStatus.ACTIVE,
                    roles);
        }
        UserProfile synced = synchronizer.synchronizeProfile(
                tenantId,
                new IdentityProfile(
                        jwt.getSubject(),
                        jwt.getClaimAsString("preferred_username"),
                        jwt.getClaimAsString("email"),
                        jwt.getClaimAsString("tenant_id")),
                roles);
        return new UserProfile(
                synced.id(),
                synced.username(),
                firstName,
                lastName,
                synced.email(),
                synced.status(),
                synced.roles());
    }

    public UserProfile updateCurrentUserProfile(String firstName, String lastName, String email) {
        Jwt jwt = UserRolePolicy.currentJwt();
        String trimmedFirstName = firstName == null ? "" : firstName.trim();
        String trimmedLastName = lastName == null ? "" : lastName.trim();
        String trimmedEmail = email == null ? "" : email.trim();
        if (trimmedFirstName.isBlank() || trimmedLastName.isBlank() || trimmedEmail.isBlank()) {
            throw new IllegalArgumentException("First name, last name and email must not be blank");
        }
        authenticationPort.updateUserProfile(jwt.getSubject(), trimmedFirstName, trimmedLastName, trimmedEmail);

        String tenantId = UserRolePolicy.optionalCurrentTenantId();
        List<UserRole> roles = UserRolePolicy.rolesFromJwt(jwt);
        if (tenantId == null || tenantId.isBlank()) {
            return new UserProfile(
                    UserRolePolicy.parseSubjectUuid(jwt.getSubject()),
                    jwt.getClaimAsString("preferred_username"),
                    trimmedFirstName,
                    trimmedLastName,
                    trimmedEmail,
                    UserStatus.ACTIVE,
                    roles);
        }
        User user = identityStore.findUserByKeycloakId(tenantId, jwt.getSubject())
                .map(existing -> {
                    existing.updateProfile(existing.getUsername(), trimmedEmail, clock.instant());
                    return identityStore.saveUser(existing);
                })
                .orElseGet(() -> identityStore.saveUser(new User(
                        tenantId,
                        jwt.getSubject(),
                        jwt.getClaimAsString("preferred_username"),
                        trimmedEmail,
                        clock.instant())));
        return UserProfile.from(user, trimmedFirstName, trimmedLastName, roles);
    }

    public void changeCurrentUserPassword(String currentPassword, String newPassword) {
        String tenantId = UserRolePolicy.optionalCurrentTenantId();
        Jwt jwt = UserRolePolicy.currentJwt();
        String jwtTenantId = jwt.getClaimAsString("tenant_id");
        if (tenantId != null && !tenantId.isBlank() && jwtTenantId != null && !tenantId.equals(jwtTenantId)) {
            log.warn("event=auth.password_change outcome=CROSS_TENANT_DENIED tenantId={}", tenantId);
            throw new CrossTenantAccessException();
        }
        if (currentPassword == null || currentPassword.isBlank() || newPassword == null || newPassword.isBlank()) {
            throw new PasswordPolicyViolationException("Current and new password must not be blank");
        }
        if (currentPassword.equals(newPassword)) {
            throw new PasswordPolicyViolationException("New password must be different from current password");
        }
        String username = jwt.getClaimAsString("preferred_username");
        if ((username == null || username.isBlank()) && tenantId != null && !tenantId.isBlank()) {
            username = identityStore.findUserByKeycloakId(tenantId, jwt.getSubject())
                    .orElseThrow(() -> new IdentityResourceNotFoundException("User", jwt.getSubject()))
                    .getUsername();
        }
        if (username == null || username.isBlank()) {
            throw new UnauthenticatedUserException();
        }
        String logTenant = tenantId == null || tenantId.isBlank() ? "platform" : tenantId;
        try {
            authenticationPort.login(username, currentPassword);
            authenticationPort.updatePassword(jwt.getSubject(), newPassword, false);
            try {
                authenticationPort.revokeUserSessions(jwt.getSubject());
            } catch (RuntimeException revokeException) {
                log.warn("event=auth.password_change outcome=SESSION_REVOKE_FAILED tenantId={} reason={}",
                        logTenant, revokeException.getClass().getSimpleName());
            }
            log.info("event=auth.password_change outcome=SUCCESS tenantId={}", logTenant);
        } catch (InvalidCredentialsException exception) {
            log.warn("event=auth.password_change outcome=INVALID_CREDENTIALS tenantId={}", logTenant);
            throw exception;
        } catch (PasswordPolicyViolationException exception) {
            log.warn("event=auth.password_change outcome=POLICY_VIOLATION tenantId={}", logTenant);
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.password_change outcome=IDP_UNAVAILABLE tenantId={}", logTenant);
            throw exception;
        }
    }
}
