package com.rafaga.backend.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import com.rafaga.backend.tenant.application.PlanLimitsDefaults;
import com.rafaga.backend.tenant.application.TenantLimitExceededException;
import com.rafaga.backend.tenant.application.TenantLimitsQuery;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class UserServicePlanLimitTest {
    private static final Instant NOW = Instant.parse("2026-11-23T12:00:00Z");

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void rejectsRegisteringStoreManagerWhenTenantReachesMaxAdminUsers() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        TenantLimitsQuery limitsQuery = mock(TenantLimitsQuery.class);

        when(store.findActiveKeycloakIds("tenant-1")).thenReturn(List.of("kc-manager-1"));
        when(auth.getUserRolesBatch(List.of("kc-manager-1")))
                .thenReturn(Map.of("kc-manager-1", List.of(UserRole.STORE_MANAGER)));
        when(limitsQuery.findLimits("tenant-1"))
                .thenReturn(Optional.of(PlanLimitsDefaults.forPlan("tenant-1", "starter", NOW)));

        UserService service = new UserService(
                auth, store, limitsQuery, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.registerTenantUser(
                "tenant-1",
                new UserRegistration("admin2", "Admin", "Two", "admin2@example.test", "StrongPass123!"),
                UserRole.STORE_MANAGER))
                .isInstanceOf(TenantLimitExceededException.class)
                .hasMessageContaining("adminUsers");
        verify(auth, never()).registerUser(any(), any(), any());
    }

    @Test
    void defaultsRegistrationToCustomerWithoutConsumingStoreAdminLimit() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        TenantLimitsQuery limitsQuery = mock(TenantLimitsQuery.class);

        UserRegistration reg = new UserRegistration("buyer1", "Buyer", "One", "buyer1@example.test", "StrongPass123!");
        when(auth.registerUser("tenant-1", reg, UserRole.CUSTOMER))
                .thenReturn(new IdentityProfile("kc-buyer-1", "buyer1", "buyer1@example.test", "tenant-1"));
        when(store.findUserByKeycloakId("tenant-1", "kc-buyer-1")).thenReturn(Optional.empty());
        when(store.saveUser(any())).thenAnswer(inv -> inv.getArgument(0));

        UserService service = new UserService(
                auth, store, limitsQuery, Clock.fixed(NOW, ZoneOffset.UTC));

        UserProfile created = service.registerTenantUser("tenant-1", reg, null);

        assertThat(created.roles()).containsExactly(UserRole.CUSTOMER);
        verify(limitsQuery, never()).findLimits(eq("tenant-1"));
    }

    @Test
    void countsOnlyStoreManagersExcludingCustomersAndSuperAdmins() {
        TenantContext.setCurrentTenantId("tenant-1");
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);

        List<String> activeIds = List.of("kc-owner", "kc-manager-1", "kc-customer-1");
        when(store.findActiveKeycloakIds("tenant-1")).thenReturn(activeIds);
        when(auth.getUserRolesBatch(activeIds)).thenReturn(Map.of(
                "kc-owner", List.of(UserRole.SUPER_ADMIN),
                "kc-manager-1", List.of(UserRole.STORE_MANAGER),
                "kc-customer-1", List.of(UserRole.CUSTOMER)));

        UserService service = new UserService(
                auth, store, null, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThat(service.countAdminUsers()).isEqualTo(1L);
    }

    @Test
    void rejectsReactivatingDisabledStoreManagerWhenLimitReached() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        TenantLimitsQuery limitsQuery = mock(TenantLimitsQuery.class);

        UUID userId = UUID.randomUUID();
        User disabledManager = new User("tenant-1", "kc-manager-2", "manager2", "m2@example.test", NOW);
        disabledManager.deactivate();
        when(store.findUserById("tenant-1", userId)).thenReturn(Optional.of(disabledManager));
        when(auth.getUserRoles("kc-manager-2")).thenReturn(List.of(UserRole.STORE_MANAGER));
        when(store.findActiveKeycloakIds("tenant-1")).thenReturn(List.of("kc-manager-1"));
        when(auth.getUserRolesBatch(List.of("kc-manager-1")))
                .thenReturn(Map.of("kc-manager-1", List.of(UserRole.STORE_MANAGER)));
        when(limitsQuery.findLimits("tenant-1"))
                .thenReturn(Optional.of(PlanLimitsDefaults.forPlan("tenant-1", "starter", NOW)));

        UserService service = new UserService(
                auth, store, limitsQuery, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.setTenantUserStatus("tenant-1", userId, UserStatus.ACTIVE))
                .isInstanceOf(TenantLimitExceededException.class)
                .hasMessageContaining("adminUsers");
        verify(auth, never()).setUserEnabled(any(), anyBoolean());
    }

    @Test
    void allowsReactivatingCustomerOrSuperAdminWhenStoreAdminLimitReached() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        TenantLimitsQuery limitsQuery = mock(TenantLimitsQuery.class);

        UUID customerId = UUID.randomUUID();
        User disabledCustomer = new User("tenant-1", "kc-customer-1", "cust1", "c1@example.test", NOW);
        disabledCustomer.deactivate();
        when(store.findUserById("tenant-1", customerId)).thenReturn(Optional.of(disabledCustomer));
        when(auth.getUserRoles("kc-customer-1")).thenReturn(List.of(UserRole.CUSTOMER));
        when(store.saveUser(any())).thenAnswer(inv -> inv.getArgument(0));

        UUID superAdminId = UUID.randomUUID();
        User disabledSuperAdmin = new User("tenant-1", "kc-owner", "owner", "owner@example.test", NOW);
        disabledSuperAdmin.deactivate();
        when(store.findUserById("tenant-1", superAdminId)).thenReturn(Optional.of(disabledSuperAdmin));
        when(auth.getUserRoles("kc-owner")).thenReturn(List.of(UserRole.SUPER_ADMIN));

        UserService service = new UserService(
                auth, store, limitsQuery, Clock.fixed(NOW, ZoneOffset.UTC));

        UserProfile customerProfile = service.setTenantUserStatus("tenant-1", customerId, UserStatus.ACTIVE);
        UserProfile superAdminProfile = service.setTenantUserStatus("tenant-1", superAdminId, UserStatus.ACTIVE);

        assertThat(customerProfile.status()).isEqualTo(UserStatus.ACTIVE);
        assertThat(superAdminProfile.status()).isEqualTo(UserStatus.ACTIVE);
        verify(auth).setUserEnabled("kc-customer-1", true);
        verify(auth).setUserEnabled("kc-owner", true);
    }

    @Test
    void registersSuperAdminAsPlatformAccountWithoutAnyTenantOrStoreLimit() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        TenantLimitsQuery limitsQuery = mock(TenantLimitsQuery.class);

        UserRegistration reg = new UserRegistration("owner", "Platform", "Owner", "owner@rafaga.app", "StrongPass123!");
        when(auth.registerUser(null, reg, UserRole.SUPER_ADMIN))
                .thenReturn(new IdentityProfile("kc-owner", "owner", "owner@rafaga.app", null));

        UserService service = new UserService(
                auth, store, limitsQuery, Clock.fixed(NOW, ZoneOffset.UTC));

        UserProfile created = service.registerSuperAdmin(reg);

        assertThat(created.roles()).containsExactly(UserRole.SUPER_ADMIN);
        assertThat(created.username()).isEqualTo("owner");
        assertThat(created.status()).isEqualTo(UserStatus.ACTIVE);
        verify(auth).registerUser(null, reg, UserRole.SUPER_ADMIN);
        verify(store, never()).saveUser(any());
        verify(limitsQuery, never()).findLimits(any());
    }

    @Test
    void rejectsRegisteringSuperAdminUnderATenant() {
        AuthenticationPort auth = mock(AuthenticationPort.class);
        IdentityStore store = mock(IdentityStore.class);
        UserRegistration reg = new UserRegistration("owner", "Platform", "Owner", "owner@rafaga.app", "StrongPass123!");

        UserService service = new UserService(auth, store, null, Clock.fixed(NOW, ZoneOffset.UTC));

        assertThatThrownBy(() -> service.registerTenantUser("tenant-1", reg, UserRole.SUPER_ADMIN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SUPER_ADMIN");
        verify(auth, never()).registerUser(any(), any(), any());
        verify(store, never()).saveUser(any());
    }
}
