package com.rafaga.backend.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
 * End-to-end storefront checkout journey:
 * product creation -> stock provisioning -> storefront browse -> guest cart -> checkout ->
 * public receipt -> stock reservation -> cross-tenant isolation.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class StorefrontCheckoutE2ETest {

    private static final String TENANT_A = "e2e-checkout-a";
    private static final String TENANT_B = "e2e-checkout-b";
    private static final String HOST_A = "a.checkout-e2e.test";
    private static final String HOST_B = "b.checkout-e2e.test";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TenantRegistry tenants;
    @Autowired private StockService stockService;

    @BeforeEach
    void registerTenants() {
        tenants.register(activeTenant(TENANT_A, HOST_A));
        tenants.register(activeTenant(TENANT_B, HOST_B));
    }

    @AfterEach
    void clearTenantContext() {
        TenantContext.clear();
    }

    @Test
    void guestCanBrowseAddToCartCheckoutAndViewIsolatedReceipt() throws Exception {
        String sku = "E2E-" + UUID.randomUUID().toString().substring(0, 8);
        MvcResult productResult = mvc.perform(post("/api/products")
                        .header("Host", HOST_A)
                        .with(storeManagerJwt(TENANT_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "sku", "PROD-" + sku,
                                "name", "Bolso Oslo E2E",
                                "description", "Cuero artesanal",
                                "basePrice", 80.00,
                                "variants", List.of(Map.of(
                                        "sku", sku,
                                        "name", "Negro",
                                        "priceAdjustment", 9.90))))))
                .andExpect(status().isCreated())
                .andReturn();

        JsonNode productJson = mapper.readTree(productResult.getResponse().getContentAsString());
        UUID productId = UUID.fromString(productJson.path("id").asString());
        UUID variantId = UUID.fromString(productJson.path("variants").get(0).path("id").asString());

        mvc.perform(put("/api/products/{productId}", productId)
                        .header("Host", HOST_A)
                        .with(storeManagerJwt(TENANT_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "name", "Bolso Oslo E2E",
                                "description", "Cuero artesanal",
                                "basePrice", 80.00,
                                "status", "ACTIVE"))))
                .andExpect(status().isOk());

        awaitAndAdjustStock(TENANT_A, productId, variantId, 10);

        // Public storefront lists the product and reports available stock
        mvc.perform(get("/api/storefront/products").header("Host", HOST_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.id=='" + productId + "')]").isNotEmpty());

        // Guest adds 3 units to cart and receives session cookie
        MvcResult cartAdd = mvc.perform(put("/api/storefront/carts/current/items")
                        .header("Host", HOST_A)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "productId", productId.toString(),
                                "variantId", variantId.toString(),
                                "quantity", 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(3))
                .andExpect(jsonPath("$.total").value(269.70))
                .andReturn();

        String setCookie = cartAdd.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).contains("rafaga_guest_session=");
        String sessionValue = setCookie.split("rafaga_guest_session=", 2)[1].split(";", 2)[0];
        Cookie guestCookie = new Cookie("rafaga_guest_session", sessionValue);

        // Guest completes checkout
        MvcResult checkoutResult = mvc.perform(post("/api/storefront/carts/current/checkout")
                        .header("Host", HOST_A)
                        .cookie(guestCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "fullName", "Camila Rojas",
                                "email", "camila@example.test",
                                "phone", "+573001112233"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHECKED_OUT"))
                .andExpect(jsonPath("$.orderId").isNotEmpty())
                .andExpect(jsonPath("$.orderPublicToken").isNotEmpty())
                .andReturn();

        JsonNode checkoutJson = mapper.readTree(checkoutResult.getResponse().getContentAsString());
        String orderId = checkoutJson.path("orderId").asString();
        String publicToken = checkoutJson.path("orderPublicToken").asString();

        // Public receipt is accessible on Tenant A, invisible on Tenant B
        mvc.perform(get("/api/storefront/orders/{token}", publicToken).header("Host", HOST_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(269.70));

        mvc.perform(get("/api/storefront/orders/{token}", publicToken).header("Host", HOST_B))
                .andExpect(status().isNotFound());

        // Stock reflects 3 reserved units and 7 remaining available
        mvc.perform(get("/api/stock/{productId}", productId)
                        .param("variantId", variantId.toString())
                        .header("Host", HOST_A)
                        .with(storeManagerJwt(TENANT_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(7))
                .andExpect(jsonPath("$.reservedQuantity").value(3));
    }

    private void awaitAndAdjustStock(String tenantId, UUID productId, UUID variantId, int quantity) throws Exception {
        long deadline = System.currentTimeMillis() + 5000L;
        while (System.currentTimeMillis() < deadline) {
            TenantContext.setCurrentTenantId(tenantId);
            try {
                stockService.adjustStock(productId, variantId, quantity, "e2e-seed");
                return;
            } catch (Exception ignored) {
                Thread.sleep(50L);
            } finally {
                TenantContext.clear();
            }
        }
        throw new IllegalStateException("Stock level was not initialized in time for product " + productId);
    }

    private static RequestPostProcessor storeManagerJwt(String tenantId) {
        return jwt()
                .jwt(j -> j.subject("mgr-" + tenantId).claim("tenant_id", tenantId))
                .authorities(new SimpleGrantedAuthority("ROLE_STORE_MANAGER"));
    }

    private static TenantConfig activeTenant(String tenantId, String host) {
        return new TenantConfig(
                tenantId,
                tenantId,
                List.of(host),
                DeploymentMode.SHARED_DB,
                null,
                "pro",
                TenantStatus.ACTIVE,
                Map.of("catalog", true, "inventory", true, "orders", true));
    }
}
