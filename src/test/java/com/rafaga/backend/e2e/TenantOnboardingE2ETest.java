package com.rafaga.backend.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.common.application.tenant.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * End-to-end tenant onboarding journey:
 * super-admin registers tenant -> configures plan limits & feature flags -> activates custom domain ->
 * verifies internal routing directory -> tenant admin manages isolated catalog on new domain.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class TenantOnboardingE2ETest {

    private static final String DIRECTORY_TOKEN = "rafaga_test_directory_internal_token";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void superAdminOnboardsTenantActivatesDomainAndStoreManagerPublishesProduct() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String initialHost = "init-" + suffix + ".onboarding-e2e.test";
        String customHost = "shop-" + suffix + ".onboarding-e2e.test";
        String frontendOrigin = "https://ui-" + suffix + ".onboarding-e2e.test";

        // 1. Register new tenant
        MvcResult created = mvc.perform(post("/api/admin/tenants")
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "name", "Tienda Onboarding " + suffix,
                                "domains", List.of(initialHost),
                                "deploymentMode", "SHARED_DB",
                                "planId", "pro"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn();
        String tenantId = mapper.readTree(created.getResponse().getContentAsString()).path("id").asString();
        assertThat(tenantId).isNotBlank();

        // 2. Configure limits and feature flags
        mvc.perform(put("/api/admin/tenants/{tenantId}/limits", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "planId", "pro",
                                "maxProducts", 500))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.maxProducts").value(500));

        mvc.perform(put("/api/admin/tenants/{tenantId}/features/catalog", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("enabled", true))))
                .andExpect(status().isOk());

        // 3. Provision and activate custom domain
        mvc.perform(post("/api/admin/tenants/{tenantId}/domains", tenantId)
                        .with(superAdmin())
                        .header("Idempotency-Key", "req-" + customHost)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "hostname", customHost,
                                "frontendOrigin", frontendOrigin))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("REQUESTED"));

        transitionDomain(tenantId, customHost, "OWNERSHIP_PENDING");
        transitionDomain(tenantId, customHost, "CERTIFICATE_PENDING");
        transitionDomain(tenantId, customHost, "TARGET_PENDING");

        mvc.perform(post("/api/admin/tenants/{tenantId}/domains/{domain}/activate", tenantId, customHost)
                        .with(superAdmin())
                        .header("Idempotency-Key", "act-" + customHost))
                .andExpect(status().isOk());

        mvc.perform(get("/api/admin/tenants/{tenantId}/domains/{domain}", tenantId, customHost)
                        .with(superAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 4. Verify custom domain appears in internal routing directory
        MvcResult dirResult = mvc.perform(get("/api/internal/tenant-directory")
                        .header("X-Tenant-Directory-Token", DIRECTORY_TOKEN))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode activeEntries = mapper.readTree(dirResult.getResponse().getContentAsString()).path("activeEntries");
        assertThat(activeEntries).anySatisfy(entry -> {
            assertThat(entry.path("hostname").asString()).isEqualTo(customHost);
            assertThat(entry.path("tenantId").asString()).isEqualTo(tenantId);
        });

        // 5. Store manager creates a product on the newly activated custom domain and storefront serves it
        MvcResult prodResult = mvc.perform(post("/api/products")
                        .header("Host", customHost)
                        .with(storeManager(tenantId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "sku", "PROD-ONB-" + suffix,
                                "name", "Camisa Lino " + suffix,
                                "description", "Colección lanzamiento",
                                "basePrice", 100.00,
                                "variants", List.of(Map.of(
                                        "sku", "ONB-" + suffix,
                                        "name", "Talla M",
                                        "priceAdjustment", 20.00))))))
                .andExpect(status().isCreated())
                .andReturn();
        String productId = mapper.readTree(prodResult.getResponse().getContentAsString()).path("id").asString();

        mvc.perform(put("/api/products/{productId}", productId)
                        .header("Host", customHost)
                        .with(storeManager(tenantId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "name", "Camisa Lino " + suffix,
                                "description", "Colección lanzamiento",
                                "basePrice", 100.00,
                                "status", "ACTIVE"))))
                .andExpect(status().isOk());

        mvc.perform(get("/api/storefront/products").header("Host", customHost))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id=='" + productId + "')]").isNotEmpty());
    }

    private void transitionDomain(String tenantId, String domain, String nextStatus) throws Exception {
        mvc.perform(post("/api/admin/tenants/{tenantId}/domains/{domain}/transition", tenantId, domain)
                        .with(superAdmin())
                        .header("Idempotency-Key", nextStatus + "-" + domain)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("targetStatus", nextStatus))))
                .andExpect(status().isOk());
    }

    private static RequestPostProcessor superAdmin() {
        return jwt()
                .jwt(j -> j.subject("super-admin-e2e"))
                .authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"));
    }

    private static RequestPostProcessor storeManager(String tenantId) {
        return jwt()
                .jwt(j -> j.subject("mgr-" + tenantId).claim("tenant_id", tenantId))
                .authorities(new SimpleGrantedAuthority("ROLE_STORE_MANAGER"));
    }
}
