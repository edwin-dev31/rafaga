package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import java.util.List;
import java.util.Map;

public final class TenantAdminLimitGuard {
    private final IdentityStore identityStore;
    private final AuthenticationPort authenticationPort;
    private final TenantLimitsQuery limitsQuery;

    public TenantAdminLimitGuard(
            IdentityStore identityStore,
            AuthenticationPort authenticationPort,
            TenantLimitsQuery limitsQuery) {
        this.identityStore = identityStore;
        this.authenticationPort = authenticationPort;
        this.limitsQuery = limitsQuery;
    }

    public long countStoreAdminUsers(String tenantId) {
        List<String> activeKeycloakIds = identityStore.findActiveKeycloakIds(tenantId);
        if (activeKeycloakIds == null || activeKeycloakIds.isEmpty()) {
            return 0L;
        }
        Map<String, List<UserRole>> rolesByKeycloakId = authenticationPort.getUserRolesBatch(activeKeycloakIds);
        if (rolesByKeycloakId == null || rolesByKeycloakId.isEmpty()) {
            return 0L;
        }
        return activeKeycloakIds.stream()
                .filter(keycloakId -> UserRolePolicy.isStoreAdminRole(rolesByKeycloakId.get(keycloakId)))
                .count();
    }

    public void enforceStoreAdminLimit(String tenantId) {
        if (limitsQuery == null) {
            return;
        }
        limitsQuery.findLimits(tenantId).ifPresent(limits -> {
            long currentStoreAdmins = countStoreAdminUsers(tenantId);
            if (currentStoreAdmins >= limits.maxAdminUsers()) {
                throw new TenantLimitExceededException("adminUsers", limits.maxAdminUsers(), currentStoreAdmins);
            }
        });
    }
}
