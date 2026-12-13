package com.rafaga.backend.identity.application.service;

import com.rafaga.backend.common.application.LogSanitizer;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.InvalidRegistrationTokenException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.application.security.RegistrationTokenValidator;
import com.rafaga.backend.identity.application.service.user.SelfServiceProfileHandler;
import com.rafaga.backend.identity.application.service.user.TenantAdminLimitGuard;
import com.rafaga.backend.identity.application.service.user.UserProfileSynchronizer;
import com.rafaga.backend.identity.application.service.user.UserRolePolicy;
import com.rafaga.backend.identity.application.service.user.UserSessionAuthenticator;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserStatus;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UserService {
    private static final Logger log = LoggerFactory.getLogger(UserService.class);

    private final AuthenticationPort authenticationPort;
    private final IdentityStore identityStore;
    private final RegistrationTokenValidator registrationTokenValidator;
    private final UserProfileSynchronizer synchronizer;
    private final UserSessionAuthenticator sessionAuthenticator;
    private final TenantAdminLimitGuard adminLimitGuard;
    private final SelfServiceProfileHandler selfServiceHandler;

    public UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            RegistrationTokenValidator registrationTokenValidator) {
        this(authenticationPort, identityStore, registrationTokenValidator, null, null, null, Clock.systemUTC());
    }

    @Autowired
    public UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            RegistrationTokenValidator registrationTokenValidator,
            ObjectProvider<TenantLimitsQuery> limitsQueryProvider,
            ObjectProvider<TenantRegistry> tenantRegistryProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(
                authenticationPort,
                identityStore,
                registrationTokenValidator,
                limitsQueryProvider.getIfAvailable(),
                tenantRegistryProvider.getIfAvailable(),
                buildRequiresNewTemplate(transactionManagerProvider.getIfAvailable()),
                Clock.systemUTC());
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            RegistrationTokenValidator registrationTokenValidator,
            Clock clock) {
        this(authenticationPort, identityStore, registrationTokenValidator, null, null, null, clock);
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            RegistrationTokenValidator registrationTokenValidator,
            TenantLimitsQuery limitsQuery,
            Clock clock) {
        this(authenticationPort, identityStore, registrationTokenValidator, limitsQuery, null, null, clock);
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            RegistrationTokenValidator registrationTokenValidator,
            TenantLimitsQuery limitsQuery,
            TenantRegistry tenantRegistry,
            TransactionTemplate requiresNewTransaction,
            Clock clock) {
        this.authenticationPort = authenticationPort;
        this.identityStore = identityStore;
        this.registrationTokenValidator = registrationTokenValidator;
        this.synchronizer = new UserProfileSynchronizer(identityStore, tenantRegistry, requiresNewTransaction, clock);
        this.sessionAuthenticator = new UserSessionAuthenticator(authenticationPort, synchronizer);
        this.adminLimitGuard = new TenantAdminLimitGuard(identityStore, authenticationPort, limitsQuery);
        this.selfServiceHandler = new SelfServiceProfileHandler(authenticationPort, identityStore, synchronizer, clock);
    }

    public AuthenticationTokens authenticateUser(String username, String password) {
        return sessionAuthenticator.authenticateUser(username, password);
    }

    public AuthenticationTokens refreshSession(String refreshToken) {
        return sessionAuthenticator.refreshSession(refreshToken);
    }

    public void logoutSession(String refreshToken) {
        sessionAuthenticator.logoutSession(refreshToken);
    }

    @Transactional(readOnly = true)
    public Page<UserProfile> listTenantUsers(String tenantId, String query, UserStatus status, Pageable pageable) {
        Page<User> users = identityStore.searchUsers(tenantId, query, status, pageable);
        List<String> keycloakIds = users.getContent().stream().map(User::getKeycloakId).toList();
        Map<String, List<String>> rolesByKeycloakId = keycloakIds.isEmpty()
                ? Map.of()
                : authenticationPort.getUserRolesBatch(keycloakIds);
        return users.map(user -> UserProfile.from(
                user,
                rolesByKeycloakId != null
                        ? rolesByKeycloakId.getOrDefault(user.getKeycloakId(), List.of())
                        : List.of()));
    }

    @Transactional(readOnly = true)
    public long countUsers() {
        return identityStore.countUsers(TenantContext.getCurrentTenantId());
    }

    @Transactional(readOnly = true)
    public long countAdminUsers() {
        return adminLimitGuard.countStoreAdminUsers(TenantContext.getCurrentTenantId());
    }

    @Transactional
    public UserProfile registerTenantUser(String tenantId, UserRegistration registration, String requestedRole) {
        String safeTenantId = LogSanitizer.sanitize(tenantId);
        String role = UserRolePolicy.normalizeRole(requestedRole);
        if ("STORE_MANAGER".equals(role)) {
            adminLimitGuard.enforceStoreAdminLimit(tenantId);
        }
        try {
            UserProfile user = synchronizer.synchronizeProfile(
                    tenantId,
                    authenticationPort.registerUser(tenantId, registration, role),
                    List.of(role));
            log.info("event=admin.user_register outcome=SUCCESS tenantId={} role={}", safeTenantId, role);
            return user;
        } catch (UserAlreadyExistsException exception) {
            log.warn("event=admin.user_register outcome=USER_ALREADY_EXISTS tenantId={}", safeTenantId);
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=admin.user_register outcome=IDP_UNAVAILABLE tenantId={}", safeTenantId);
            throw exception;
        }
    }

    @Transactional
    public UserProfile setTenantUserStatus(String tenantId, UUID userId, UserStatus targetStatus) {
        String safeTenantId = LogSanitizer.sanitize(tenantId);
        User user = findUser(tenantId, userId);
        boolean enable = targetStatus == UserStatus.ACTIVE;
        List<String> roles = UserRolePolicy.safeRoles(authenticationPort.getUserRoles(user.getKeycloakId()));
        if (enable && user.getStatus() != UserStatus.ACTIVE && UserRolePolicy.isStoreAdminRole(roles)) {
            adminLimitGuard.enforceStoreAdminLimit(tenantId);
        }
        authenticationPort.setUserEnabled(user.getKeycloakId(), enable);
        if (enable) {
            user.activate();
        } else {
            user.deactivate();
        }
        User saved = identityStore.saveUser(user);
        log.info("event=admin.user_status outcome=SUCCESS tenantId={} userId={} status={}",
                safeTenantId, userId, targetStatus);
        return UserProfile.from(saved, roles);
    }

    @Transactional
    public UserProfile updateTenantUserRoles(String tenantId, UUID userId, List<String> requestedRoles) {
        String safeTenantId = LogSanitizer.sanitize(tenantId);
        List<String> normalizedRoles = UserRolePolicy.normalizeRoleList(requestedRoles);
        User user = findUser(tenantId, userId);
        List<String> currentRoles = UserRolePolicy.safeRoles(authenticationPort.getUserRoles(user.getKeycloakId()));
        boolean wasStoreAdmin = UserRolePolicy.isStoreAdminRole(currentRoles);
        boolean becomesStoreAdmin = UserRolePolicy.isStoreAdminRole(normalizedRoles);
        if (user.getStatus() == UserStatus.ACTIVE && !wasStoreAdmin && becomesStoreAdmin) {
            adminLimitGuard.enforceStoreAdminLimit(tenantId);
        }
        try {
            List<String> updatedRoles = UserRolePolicy.safeRoles(
                    authenticationPort.replaceUserRoles(user.getKeycloakId(), normalizedRoles));
            log.info("event=admin.user_roles outcome=SUCCESS tenantId={} userId={} roles={}",
                    safeTenantId, userId, updatedRoles);
            return UserProfile.from(user, updatedRoles);
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=admin.user_roles outcome=IDP_UNAVAILABLE tenantId={} userId={}", safeTenantId, userId);
            throw exception;
        }
    }

    @Transactional
    public UserProfile registerUser(String registrationToken, UserRegistration registration) {
        String tenantId = TenantContext.getCurrentTenantId();
        try {
            registrationTokenValidator.validate(registrationToken);
            adminLimitGuard.enforceStoreAdminLimit(tenantId);
            UserProfile user = synchronizer.synchronizeProfile(
                    tenantId, authenticationPort.registerUser(tenantId, registration), List.of());
            log.info("event=auth.register outcome=SUCCESS tenantId={}", tenantId);
            return user;
        } catch (InvalidRegistrationTokenException exception) {
            log.warn("event=auth.register outcome=INVALID_TOKEN tenantId={}", tenantId);
            throw exception;
        } catch (UserAlreadyExistsException exception) {
            log.warn("event=auth.register outcome=USER_ALREADY_EXISTS tenantId={}", tenantId);
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.register outcome=IDP_UNAVAILABLE tenantId={}", tenantId);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public UserProfile getUserById(UUID userId) {
        User user = findUser(TenantContext.getCurrentTenantId(), userId);
        return UserProfile.from(user, UserRolePolicy.safeRoles(authenticationPort.getUserRoles(user.getKeycloakId())));
    }

    @Transactional
    public UserProfile getCurrentUser() {
        return selfServiceHandler.getCurrentUser();
    }

    @Transactional
    public UserProfile updateCurrentUserProfile(String firstName, String lastName, String email) {
        return selfServiceHandler.updateCurrentUserProfile(firstName, lastName, email);
    }

    @Transactional
    public UserProfile synchronizeCurrentUser(String accessToken) {
        return synchronizer.synchronizeProfile(
                TenantContext.getCurrentTenantId(), authenticationPort.syncUserFromKeycloak(accessToken), List.of());
    }

    @Transactional
    public void changeCurrentUserPassword(String currentPassword, String newPassword) {
        selfServiceHandler.changeCurrentUserPassword(currentPassword, newPassword);
    }

    @Transactional
    public void resetUserPassword(UUID userId, String newPassword, boolean temporary) {
        resetTenantUserPassword(TenantContext.getCurrentTenantId(), userId, newPassword, temporary);
    }

    @Transactional
    public void resetTenantUserPassword(String tenantId, UUID userId, String newPassword, boolean temporary) {
        if (newPassword == null || newPassword.isBlank()) {
            throw new PasswordPolicyViolationException("New password must not be blank");
        }
        String safeTenantId = LogSanitizer.sanitize(tenantId);
        User user = findUser(tenantId, userId);
        try {
            authenticationPort.updatePassword(user.getKeycloakId(), newPassword, temporary);
            try {
                authenticationPort.revokeUserSessions(user.getKeycloakId());
            } catch (RuntimeException revokeException) {
                log.warn("event=auth.password_reset outcome=SESSION_REVOKE_FAILED tenantId={} targetUserId={} reason={}",
                        safeTenantId, userId, revokeException.getClass().getSimpleName());
            }
            log.info("event=auth.password_reset outcome=SUCCESS tenantId={} targetUserId={}", safeTenantId, userId);
        } catch (PasswordPolicyViolationException exception) {
            log.warn("event=auth.password_reset outcome=POLICY_VIOLATION tenantId={} targetUserId={}",
                    safeTenantId, userId);
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.password_reset outcome=IDP_UNAVAILABLE tenantId={} targetUserId={}",
                    safeTenantId, userId);
            throw exception;
        }
    }

    private User findUser(String tenantId, UUID userId) {
        return identityStore.findUserById(tenantId, userId)
                .orElseThrow(() -> new IdentityResourceNotFoundException("User", userId));
    }

    private static TransactionTemplate buildRequiresNewTemplate(PlatformTransactionManager transactionManager) {
        if (transactionManager == null) {
            return null;
        }
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }
}
