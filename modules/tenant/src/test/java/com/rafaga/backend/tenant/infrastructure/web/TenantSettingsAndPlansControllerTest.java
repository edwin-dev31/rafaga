package com.rafaga.backend.tenant.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.tenant.application.plan.PlanFeatureDefaults;
import com.rafaga.backend.tenant.application.service.TenantSettingsService;
import com.rafaga.backend.tenant.application.service.TenantSettingsService.TenantSettingsView;
import java.time.Instant;
import java.util.Map;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TenantSettingsAndPlansControllerTest {

    @Test
    void tenantSettingsControllerGetsUpdatesAndHandlesBadRequest() throws Exception {
        TenantSettingsService service = mock(TenantSettingsService.class);
        TenantSettingsView view = new TenantSettingsView(
                "t-1", "Mi Tienda", "COP", "America/Bogota",
                "hola@tienda.com", "3001234567", "3001234567", "Calle 1",
                "#0B1F3B", "#FF6B35", Instant.parse("2026-12-04T12:00:00Z"));
        when(service.getCurrentSettings()).thenReturn(view);
        when(service.updateCurrentSettings(any())).thenReturn(view);

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantSettingsController(service)).build();

        mvc.perform(get("/api/tenant/settings"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Mi Tienda"))
                .andExpect(jsonPath("$.currency").value("COP"));

        mvc.perform(put("/api/tenant/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Mi Tienda\",\"currency\":\"COP\",\"timezone\":\"America/Bogota\",\"primaryColor\":\"#0B1F3B\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.primaryColor").value("#0B1F3B"));

        when(service.updateCurrentSettings(any())).thenThrow(new IllegalArgumentException("Invalid color"));
        mvc.perform(put("/api/tenant/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"primaryColor\":\"bad\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }

    @Test
    void storefrontSettingsControllerReturnsPublicCachedSettings() throws Exception {
        TenantSettingsService service = mock(TenantSettingsService.class);
        when(service.getCurrentSettings()).thenReturn(new TenantSettingsView(
                "t-1", "Tienda Publica", "COP", "America/Bogota",
                "info@tienda.com", null, "3009998877", null, "#0B1F3B", "#FF6B35", null));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new StorefrontSettingsController(service)).build();

        mvc.perform(get("/api/storefront/settings"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, Matchers.containsString("max-age=60")))
                .andExpect(jsonPath("$.displayName").value("Tienda Publica"))
                .andExpect(jsonPath("$.whatsappNumber").value("3009998877"));
    }

    @Test
    void planAdminControllerReturnsStarterProAndEnterpriseDefinitions() throws Exception {
        PlanFeatureDefaults defaults = planId -> Map.of("catalog", true, "analytics", !"starter".equals(planId));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new PlanAdminController(defaults)).build();

        mvc.perform(get("/api/admin/plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value("starter"))
                .andExpect(jsonPath("$[0].defaultLimits.maxProducts").value(100))
                .andExpect(jsonPath("$[1].id").value("pro"))
                .andExpect(jsonPath("$[1].defaultLimits.maxProducts").value(500))
                .andExpect(jsonPath("$[2].id").value("enterprise"))
                .andExpect(jsonPath("$[2].defaultLimits.maxProducts").value(1000));

        assertThat(defaults.featuresFor("pro")).containsEntry("analytics", true);
    }
}
