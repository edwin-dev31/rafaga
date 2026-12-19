package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.identity.application.service.UserProfile;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.CrossTenantAccessException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.time.Clock;
import java.util.List;
import org.springframework.transaction.support.TransactionTemplate;

public final class UserProfileSynchronizer {
    private final IdentityStore identityStore;
    private final TenantRegistry tenantRegistry;
    private final TransactionTemplate requiresNewTransaction;
    private final Clock clock;

    public UserProfileSynchronizer(
            IdentityStore identityStore,
            TenantRegistry tenantRegistry,
            TransactionTemplate requiresNewTransaction,
            Clock clock) {
        this.identityStore = identityStore;
        this.tenantRegistry = tenantRegistry;
        this.requiresNewTransaction = requiresNewTransaction;
        this.clock = clock;
    }

    public UserProfile synchronizeProfile(String tenantId, IdentityProfile profile, List<UserRole> roles) {
        String profileTenantId = profile.tenantId();
        if (profileTenantId != null && !tenantId.equals(profileTenantId)) {
            throw new CrossTenantAccessException();
        }
        User user = identityStore.findUserByKeycloakId(tenantId, profile.keycloakId()).orElse(null);
        if (user == null) {
            user = new User(tenantId, profile.keycloakId(), profile.username(), profile.email(), clock.instant());
        } else {
            if (user.getStatus() == UserStatus.DISABLED) {
                throw new InvalidCredentialsException();
            }
            user.updateProfile(profile.username(), profile.email(), clock.instant());
        }
        return UserProfile.from(identityStore.saveUser(user), UserRolePolicy.safeRoles(roles));
    }

    void synchronizeProfileInTransaction(String tenantId, IdentityProfile profile) {
        if (requiresNewTransaction != null) {
            requiresNewTransaction.executeWithoutResult(status -> synchronizeProfile(tenantId, profile, List.of()));
        } else {
            synchronizeProfile(tenantId, profile, List.of());
        }
    }

    void synchronizeProfileInTenant(String tenantId, IdentityProfile profile) {
        TenantContext.runAs(tenantId, () -> synchronizeProfileInTransaction(tenantId, profile));
    }

    void verifyUserNotDisabledInTransaction(String tenantId, String keycloakId) {
        if (requiresNewTransaction != null) {
            requiresNewTransaction.executeWithoutResult(status -> verifyUserNotDisabled(tenantId, keycloakId));
        } else {
            verifyUserNotDisabled(tenantId, keycloakId);
        }
    }

    void verifyUserNotDisabledInTenant(String tenantId, String keycloakId) {
        TenantContext.runAs(tenantId, () -> verifyUserNotDisabledInTransaction(tenantId, keycloakId));
    }

    void verifyActiveTenant(String tenantId) {
        if (tenantRegistry == null) {
            return;
        }
        TenantConfig tenant = tenantRegistry.findById(tenantId)
                .orElseThrow(CrossTenantAccessException::new);
        if (tenant.status() != TenantStatus.ACTIVE) {
            throw new InvalidCredentialsException();
        }
    }

    private void verifyUserNotDisabled(String tenantId, String keycloakId) {
        identityStore.findUserByKeycloakId(tenantId, keycloakId)
                .filter(user -> user.getStatus() == UserStatus.DISABLED)
                .ifPresent(user -> {
                    throw new InvalidCredentialsException();
                });
    }
}
