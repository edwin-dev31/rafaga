package com.rafaga.backend.identity.application.service;

import com.rafaga.backend.common.application.LogSanitizer;
import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.application.port.RoleUserSummary;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.application.service.user.SelfServiceProfileHandler;
import com.rafaga.backend.identity.application.service.user.TenantAdminLimitGuard;
import com.rafaga.backend.identity.application.service.user.UserProfileSynchronizer;
import com.rafaga.backend.identity.application.service.user.UserRolePolicy;
import com.rafaga.backend.identity.application.service.user.UserSessionAuthenticator;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import java.time.Clock;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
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
    private final TenantRegistry tenantRegistry;
    private final UserProfileSynchronizer synchronizer;
    private final UserSessionAuthenticator sessionAuthenticator;
    private final TenantAdminLimitGuard adminLimitGuard;
    private final SelfServiceProfileHandler selfServiceHandler;

    public UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore) {
        this(authenticationPort, identityStore, null, null, null, Clock.systemUTC());
    }

    @Autowired
    public UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            ObjectProvider<TenantLimitsQuery> limitsQueryProvider,
            ObjectProvider<TenantRegistry> tenantRegistryProvider,
            ObjectProvider<PlatformTransactionManager> transactionManagerProvider) {
        this(
                authenticationPort,
                identityStore,
                limitsQueryProvider.getIfAvailable(),
                tenantRegistryProvider.getIfAvailable(),
                buildRequiresNewTemplate(transactionManagerProvider.getIfAvailable()),
                Clock.systemUTC());
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            Clock clock) {
        this(authenticationPort, identityStore, null, null, null, clock);
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            TenantLimitsQuery limitsQuery,
            Clock clock) {
        this(authenticationPort, identityStore, limitsQuery, null, null, clock);
    }

    UserService(
            AuthenticationPort authenticationPort,
            IdentityStore identityStore,
            TenantLimitsQuery limitsQuery,
            TenantRegistry tenantRegistry,
            TransactionTemplate requiresNewTransaction,
            Clock clock) {
        this.authenticationPort = authenticationPort;
        this.identityStore = identityStore;
        this.tenantRegistry = tenantRegistry;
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
    public Page<StoreManagerSummary> listStoreManagers(String query, UserStatus status, Pageable pageable) {
        String normalizedQuery = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        Map<String, String> tenantNames = new HashMap<>();
        List<StoreManagerSummary> filtered = authenticationPort.listUsersByRole(UserRole.STORE_MANAGER).stream()
                .map(user -> toStoreManagerSummary(user, tenantNames))
                .filter(manager -> status == null || manager.status() == status)
                .filter(manager -> matchesStoreManagerQuery(manager, normalizedQuery))
                .sorted(Comparator.comparing(
                        manager -> manager.username() == null ? "" : manager.username().toLowerCase(Locale.ROOT)))
                .toList();

        Pageable effectivePageable = pageable == null || pageable.isUnpaged()
                ? PageRequest.of(0, 20)
                : PageRequest.of(Math.max(0, pageable.getPageNumber()), Math.min(Math.max(1, pageable.getPageSize()), 100));
        int start = (int) Math.min(effectivePageable.getOffset(), filtered.size());
        int end = Math.min(start + effectivePageable.getPageSize(), filtered.size());
        return new PageImpl<>(filtered.subList(start, end), effectivePageable, filtered.size());
    }

    private StoreManagerSummary toStoreManagerSummary(RoleUserSummary user, Map<String, String> tenantNameCache) {
        String tenantId = user.tenantId();
        String tenantName = resolveTenantName(tenantId, tenantNameCache);
        UserStatus userStatus = user.enabled() ? UserStatus.ACTIVE : UserStatus.DISABLED;
        return new StoreManagerSummary(
                user.keycloakId(),
                user.username(),
                user.email(),
                userStatus,
                tenantId,
                tenantName);
    }

    private String resolveTenantName(String tenantId, Map<String, String> cache) {
        if (tenantRegistry == null || tenantId == null || tenantId.isBlank()) {
            return null;
        }
        return cache.computeIfAbsent(tenantId, id -> tenantRegistry.findById(id)
                .map(TenantConfig::name)
                .orElse(null));
    }

    private static boolean matchesStoreManagerQuery(StoreManagerSummary manager, String normalizedQuery) {
        if (normalizedQuery.isEmpty()) {
            return true;
        }
        return containsIgnoreCase(manager.username(), normalizedQuery)
                || containsIgnoreCase(manager.email(), normalizedQuery)
                || containsIgnoreCase(manager.tenantId(), normalizedQuery)
                || containsIgnoreCase(manager.tenantName(), normalizedQuery);
    }

    private static boolean containsIgnoreCase(String value, String needle) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(needle);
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

    public UserProfile registerSuperAdmin(UserRegistration registration) {
        UserRole role = UserRole.SUPER_ADMIN;
        try {
            IdentityProfile platformProfile = authenticationPort.registerUser(null, registration, role);
            log.info("event=admin.super_admin_register outcome=SUCCESS tenantId=platform role={}", role.roleName());
            return new UserProfile(
                    UserRolePolicy.parseSubjectUuid(platformProfile.keycloakId()),
                    platformProfile.username(),
                    platformProfile.email(),
                    UserStatus.ACTIVE,
                    List.of(role.roleName()));
        } catch (UserAlreadyExistsException exception) {
            log.warn("event=admin.super_admin_register outcome=USER_ALREADY_EXISTS tenantId=platform");
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=admin.super_admin_register outcome=IDP_UNAVAILABLE tenantId=platform");
            throw exception;
        }
    }

    @Transactional
    public UserProfile registerTenantUser(String tenantId, UserRegistration registration, UserRole requestedRole) {
        String safeTenantId = LogSanitizer.sanitize(tenantId);
        UserRole role = UserRole.orDefault(requestedRole);
        if (role.isPlatformScoped()) {
            throw new IllegalArgumentException(
                    "Platform role " + role.roleName() + " cannot be created under a tenant");
        }
        if (role == UserRole.STORE_MANAGER) {
            adminLimitGuard.enforceStoreAdminLimit(tenantId);
        }
        try {
            UserProfile user = synchronizer.synchronizeProfile(
                    tenantId,
                    authenticationPort.registerUser(tenantId, registration, role),
                    List.of(role.roleName()));
            log.info("event=admin.user_register outcome=SUCCESS tenantId={} role={}", safeTenantId, role.roleName());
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
