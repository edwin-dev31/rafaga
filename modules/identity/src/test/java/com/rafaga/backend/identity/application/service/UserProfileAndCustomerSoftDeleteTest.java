package com.rafaga.backend.identity.application.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.CustomerStore;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.application.security.RegistrationTokenValidator;
import com.rafaga.backend.identity.domain.model.Customer;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.identity.domain.model.UserStatus;
import com.rafaga.backend.identity.infrastructure.web.CustomerController;
import com.rafaga.backend.identity.infrastructure.web.UserController;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UserProfileAndCustomerSoftDeleteTest {
    private static final Instant NOW = Instant.parse("2026-12-04T12:00:00Z");

    private AuthenticationPort authPort;
    private IdentityStore identityStore;
    private UserService userService;

    @BeforeEach
    void setUp() {
        authPort = mock(AuthenticationPort.class);
        identityStore = mock(IdentityStore.class);
        RegistrationTokenValidator validator = mock(RegistrationTokenValidator.class);
        userService = new UserService(authPort, identityStore, validator, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        TenantContext.clear();
    }

    private void authenticateAs(String sub, String username, String email, List<String> roles) {
        Jwt jwt = Jwt.withTokenValue("tok")
                .header("alg", "none")
                .subject(sub)
                .claim("preferred_username", username)
                .claim("given_name", "Admin")
                .claim("family_name", "Plataforma")
                .claim("email", email)
                .claim("roles", roles)
                .claim("realm_access", Map.of("roles", roles))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    @Test
    void platformSuperAdminWithoutTenantCanReadUpdateProfileAndChangePassword() {
        String sub = UUID.randomUUID().toString();
        authenticateAs(sub, "superadmin", "admin@rafaga.app", List.of("SUPER_ADMIN"));

        UserProfile current = userService.getCurrentUser();
        assertThat(current.username()).isEqualTo("superadmin");
        assertThat(current.firstName()).isEqualTo("Admin");
        assertThat(current.lastName()).isEqualTo("Plataforma");
        assertThat(current.status()).isEqualTo(UserStatus.ACTIVE);

        UserProfile updated = userService.updateCurrentUserProfile("Edwin", "Ráfaga", "edwin@rafaga.app");
        assertThat(updated.firstName()).isEqualTo("Edwin");
        assertThat(updated.lastName()).isEqualTo("Ráfaga");
        assertThat(updated.email()).isEqualTo("edwin@rafaga.app");
        verify(authPort).updateUserProfile(sub, "Edwin", "Ráfaga", "edwin@rafaga.app");

        userService.changeCurrentUserPassword("OldPass123!", "NewPass456!");
        verify(authPort).login("superadmin", "OldPass123!");
        verify(authPort).updatePassword(sub, "NewPass456!", false);
    }

    @Test
    void tenantUserCanUpdateProfileAndPersistLocally() {
        String sub = UUID.randomUUID().toString();
        TenantContext.setCurrentTenantId("tenant-1");
        authenticateAs(sub, "manager", "mgr@tienda.com", List.of("STORE_MANAGER"));
        User existing = new User("tenant-1", sub, "manager", "mgr@tienda.com", NOW);
        when(identityStore.findUserByKeycloakId("tenant-1", sub)).thenReturn(Optional.of(existing));
        when(identityStore.saveUser(any(User.class))).thenAnswer(inv -> inv.getArgument(0));

        UserProfile updated = userService.updateCurrentUserProfile("Laura", "Gómez", "laura@tienda.com");
        assertThat(updated.email()).isEqualTo("laura@tienda.com");
        assertThat(updated.firstName()).isEqualTo("Laura");
        verify(identityStore).saveUser(existing);
    }

    @Test
    void userControllerPutMeUpdatesProfile() throws Exception {
        UserService mockService = mock(UserService.class);
        UUID id = UUID.randomUUID();
        when(mockService.updateCurrentUserProfile("Ana", "López", "ana@rafaga.app"))
                .thenReturn(new UserProfile(id, "ana", "Ana", "López", "ana@rafaga.app", UserStatus.ACTIVE, List.of("STORE_MANAGER")));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new UserController(mockService)).build();
        mvc.perform(put("/api/users/me")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Ana\",\"lastName\":\"López\",\"email\":\"ana@rafaga.app\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.firstName").value("Ana"))
                .andExpect(jsonPath("$.lastName").value("López"))
                .andExpect(jsonPath("$.email").value("ana@rafaga.app"));
    }

    @Test
    void customerSoftDeleteMarksDeletedAtAndControllerReturnsNoContent() throws Exception {
        TenantContext.setCurrentTenantId("tenant-1");
        CustomerStore customerStore = mock(CustomerStore.class);
        Customer customer = new Customer("tenant-1", "Carlos", "carlos@test.com", "3001234567", null, NOW);
        UUID customerId = customer.getId();
        when(customerStore.findById("tenant-1", customerId)).thenReturn(Optional.of(customer));
        when(customerStore.save(any(Customer.class))).thenAnswer(inv -> inv.getArgument(0));

        CustomerService customerService = new CustomerService(customerStore, Clock.fixed(NOW, ZoneOffset.UTC));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new CustomerController(customerService)).build();

        mvc.perform(delete("/api/customers/" + customerId))
                .andExpect(status().isNoContent());

        assertThat(customer.isDeleted()).isTrue();
        assertThat(customer.getDeletedAt()).isEqualTo(NOW);
        verify(customerStore).save(customer);
    }
}
