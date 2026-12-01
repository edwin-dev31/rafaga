package com.rafaga.backend.integration.billing;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Task 9.4: Verifies SUPER_ADMIN vs STORE_MANAGER vs anonymous authorization on
 * /api/admin/billing/**, HMAC rejection on /api/internal/billing/scheduler/run,
 * and public accessibility + signature validation on /api/public/webhooks/billing/**.
 */
@SpringBootTest
@AutoConfigureMockMvc
class BillingSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void adminBillingSettingsRequiresSuperAdminRole() throws Exception {
        // Anonymous -> 401
        mockMvc.perform(get("/api/admin/billing/settings"))
                .andExpect(status().isUnauthorized());

        // STORE_MANAGER -> 403
        mockMvc.perform(get("/api/admin/billing/settings")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_STORE_MANAGER"))))
                .andExpect(status().isForbidden());

        // SUPER_ADMIN -> 200 with defaults
        mockMvc.perform(get("/api/admin/billing/settings")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultPaymentProvider").value("WOMPI"))
                .andExpect(jsonPath("$.defaultDevFirstPercent").value(25))
                .andExpect(jsonPath("$.defaultDevSecondPercent").value(75));
    }

    @Test
    void schedulerEndpointRejectsMissingOrInvalidHmac() throws Exception {
        mockMvc.perform(post("/api/internal/billing/scheduler/run")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"trigger\":\"test\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BILLING_SCHEDULER_UNAUTHORIZED"));
    }

    @Test
    void webhookEndpointIsPubliclyReachableAndRejectsInvalidSignature() throws Exception {
        mockMvc.perform(post("/api/public/webhooks/billing/wompi")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"event\":\"transaction.updated\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BILLING_WEBHOOK_INVALID_SIGNATURE"));
    }
}
