package com.rafaga.backend.identity.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.identity.application.service.UserProfile;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.rafaga.backend.identity.domain.model.UserStatus;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class SuperAdminControllerTest {

    @Test
    void registersPlatformSuperAdminWithoutTenantId() throws Exception {
        UserService service = mock(UserService.class);
        UUID id = UUID.randomUUID();
        when(service.registerSuperAdmin(any()))
                .thenReturn(new UserProfile(id, "owner2", "owner2@rafaga.app", UserStatus.ACTIVE, List.of(UserRole.SUPER_ADMIN)));

        mockMvc(service).perform(post("/api/admin/super-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "owner2",
                                  "firstName": "Platform",
                                  "lastName": "Owner",
                                  "email": "owner2@rafaga.app",
                                  "password": "StrongPassword123!"
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.username").value("owner2"))
                .andExpect(jsonPath("$.email").value("owner2@rafaga.app"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.roles").doesNotExist());
    }

    @Test
    void rejectsDuplicateSuperAdminWithConflictAndInvalidPayloadWithBadRequest() throws Exception {
        UserService service = mock(UserService.class);
        when(service.registerSuperAdmin(any())).thenThrow(new UserAlreadyExistsException("exists"));

        MockMvc mvc = mockMvc(service);
        mvc.perform(post("/api/admin/super-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "owner2",
                                  "firstName": "Platform",
                                  "lastName": "Owner",
                                  "email": "owner2@rafaga.app",
                                  "password": "StrongPassword123!"
                                }
                                """))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("CONFLICT"));

        mvc.perform(post("/api/admin/super-admins")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "owner2",
                                  "firstName": "Platform",
                                  "lastName": "Owner",
                                  "email": "not-an-email",
                                  "password": "short"
                                }
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }

    private MockMvc mockMvc(UserService service) {
        return MockMvcBuilders.standaloneSetup(new SuperAdminController(service))
                .setControllerAdvice(new IdentityExceptionHandler())
                .build();
    }
}
