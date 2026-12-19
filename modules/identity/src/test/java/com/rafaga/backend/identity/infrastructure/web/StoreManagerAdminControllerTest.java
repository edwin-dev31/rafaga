package com.rafaga.backend.identity.infrastructure.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.service.StoreManagerSummary;
import com.rafaga.backend.identity.application.service.UserService;
import com.rafaga.backend.identity.domain.model.UserStatus;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.web.PageableHandlerMethodArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class StoreManagerAdminControllerTest {

    @Test
    void listsStoreManagersGloballyWithMinimalDtoAndFilters() throws Exception {
        UserService service = mock(UserService.class);
        when(service.listStoreManagers(eq("ana"), eq(UserStatus.ACTIVE), any()))
                .thenReturn(new PageImpl<>(
                        List.of(new StoreManagerSummary(
                                "kc-1", "ana.store", "ana@tienda.test", UserStatus.ACTIVE, "tenant-1", "Tienda Ana")),
                        PageRequest.of(0, 20),
                        1));

        mockMvc(service).perform(get("/api/admin/store-managers")
                        .param("q", "ana")
                        .param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].id").value("kc-1"))
                .andExpect(jsonPath("$.content[0].username").value("ana.store"))
                .andExpect(jsonPath("$.content[0].email").value("ana@tienda.test"))
                .andExpect(jsonPath("$.content[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.content[0].tenantId").value("tenant-1"))
                .andExpect(jsonPath("$.content[0].tenantName").value("Tienda Ana"))
                .andExpect(jsonPath("$.content[0].roles").doesNotExist())
                .andExpect(jsonPath("$.content[0].firstName").doesNotExist());
    }

    @Test
    void returnsServiceUnavailableWhenIdentityProviderIsDown() throws Exception {
        UserService service = mock(UserService.class);
        when(service.listStoreManagers(any(), any(), any()))
                .thenThrow(new IdentityProviderUnavailableException("Keycloak unavailable"));

        mockMvc(service).perform(get("/api/admin/store-managers"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("IDENTITY_PROVIDER_UNAVAILABLE"));
    }

    private MockMvc mockMvc(UserService service) {
        return MockMvcBuilders.standaloneSetup(new StoreManagerAdminController(service))
                .setCustomArgumentResolvers(new PageableHandlerMethodArgumentResolver())
                .setControllerAdvice(new IdentityExceptionHandler())
                .build();
    }
}
