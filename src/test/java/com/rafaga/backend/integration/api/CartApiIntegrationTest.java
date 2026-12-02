package com.rafaga.backend.integration.api;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.port.IdentityStore;
import com.rafaga.backend.identity.domain.model.User;
import com.rafaga.backend.inventory.application.service.StockService;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.time.Instant;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CartApiIntegrationTest {
    private static final String TENANT_A = "cart-test-a";
    private static final String TENANT_B = "cart-test-b";
    private static final String HOST_A = "a.cart.test";
    private static final String HOST_B = "b.cart.test";

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TenantRegistry tenants;
    @Autowired private IdentityStore identities;
    @Autowired private StockService stock;

    @BeforeEach
    void registerTenants() {
        tenants.register(tenant(TENANT_A, HOST_A));
        tenants.register(tenant(TENANT_B, HOST_B));
        tenants.findById(TENANT_A);
        tenants.findById(TENANT_B);
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    @Test
    void createsPricesAndChecksOutTheActiveCart() throws Exception {
        Customer customer = createCustomer(TENANT_A, "cart-owner");
        ProductFixture product = createProductWithVariant(customer);
        awaitStock(customer, product.id(), product.variantId());
        adjustStock(TENANT_A, product.id(), product.variantId(), 10);

        MvcResult created = mvc.perform(get("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.items").isEmpty())
                .andReturn();
        String cartId = mapper.readTree(created.getResponse().getContentAsString()).path("id").asText();

        mvc.perform(put("/api/carts/items").header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemBody(customer, product, 2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].quantity").value(2))
                .andExpect(jsonPath("$.items[0].unitPrice").value(12.50))
                .andExpect(jsonPath("$.total").value(25.00));

        mvc.perform(get("/api/carts/{cartId}", cartId).header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(cartId))
                .andExpect(jsonPath("$.total").value(25.00));

        MvcResult checkedOut = mvc.perform(post("/api/carts/checkout").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHECKED_OUT"))
                .andExpect(jsonPath("$.checkedOutAt").isNotEmpty())
                .andExpect(jsonPath("$.orderId").isNotEmpty())
                .andExpect(jsonPath("$.orderPublicToken").isNotEmpty())
                .andReturn();
        var checkedOutJson = mapper.readTree(checkedOut.getResponse().getContentAsString());
        String orderId = checkedOutJson.path("orderId").asText();
        String publicToken = checkedOutJson.path("orderPublicToken").asText();

        mvc.perform(get("/api/storefront/orders/{publicToken}", publicToken).header("Host", HOST_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.orderId").value(orderId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(25.00))
                .andExpect(jsonPath("$.items[0].variantName").value("Large"));

        mvc.perform(get("/api/storefront/orders/{publicToken}", publicToken).header("Host", HOST_B))
                .andExpect(status().isNotFound());

        mvc.perform(get("/api/orders/{orderId}", orderId).header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(orderId))
                .andExpect(jsonPath("$.cartId").value(cartId))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.total").value(25.00));

        mvc.perform(get("/api/stock/{productId}", product.id())
                        .param("variantId", product.variantId().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableQuantity").value(8))
                .andExpect(jsonPath("$.reservedQuantity").value(2));

        MvcResult next = mvc.perform(get("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.items").isEmpty())
                .andReturn();
        String nextCartId = mapper.readTree(next.getResponse().getContentAsString()).path("id").asText();
        org.assertj.core.api.Assertions.assertThat(nextCartId).isNotEqualTo(cartId);
    }

    @Test
    void rollsBackCheckoutAndKeepsCartActiveWhenStockIsInsufficient() throws Exception {
        Customer customer = createCustomer(TENANT_A, "cart-nostock");
        ProductFixture product = createProductWithVariant(customer);
        awaitStock(customer, product.id(), product.variantId());

        upsertItem(customer, product, 3);

        mvc.perform(post("/api/carts/checkout").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isConflict());

        mvc.perform(get("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.items[0].quantity").value(3));
    }

    @Test
    void hidesCartsFromOtherTenantsAndCustomers() throws Exception {
        Customer owner = createCustomer(TENANT_A, "cart-owner");
        Customer otherCustomer = createCustomer(TENANT_A, "cart-other");
        Customer foreignCustomer = createCustomer(TENANT_B, "cart-foreign");
        ProductFixture product = createProductWithVariant(owner);

        String cartId = upsertItem(owner, product, 1);

        mvc.perform(get("/api/carts").param("customerId", owner.id().toString())
                        .header("Host", HOST_A).with(jwtForCustomer(TENANT_A, otherCustomer.keycloakId())))
                .andExpect(status().isForbidden());

        mvc.perform(get("/api/carts/{cartId}", cartId).header("Host", HOST_B)
                        .with(jwtFor(TENANT_B, foreignCustomer.keycloakId())))
                .andExpect(status().isNotFound());

        mvc.perform(put("/api/carts/items").header("Host", HOST_B)
                        .with(jwtFor(TENANT_B, foreignCustomer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemBody(foreignCustomer, product, 1)))
                .andExpect(status().isNotFound());
    }

    @Test
    void abandonsCartAndRejectsInvalidOperations() throws Exception {
        Customer customer = createCustomer(TENANT_A, "cart-abandon");
        ProductFixture product = createProductWithVariant(customer);

        mvc.perform(get("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk());
        mvc.perform(post("/api/carts/checkout").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isConflict());

        mvc.perform(put("/api/carts/items").header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemBody(customer, product, 0)))
                .andExpect(status().isBadRequest());

        upsertItem(customer, product, 1);

        mvc.perform(delete("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/carts").param("customerId", customer.id().toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, customer.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void storeManagerManagesAndChecksOutAssistedCartForSameTenantDirectoryCustomerOnly() throws Exception {
        Customer managerA = createCustomer(TENANT_A, "assisted-mgr-a");
        Customer managerB = createCustomer(TENANT_B, "assisted-mgr-b");
        ProductFixture product = createProductWithVariant(managerA);
        awaitStock(managerA, product.id(), product.variantId());
        adjustStock(TENANT_A, product.id(), product.variantId(), 10);

        MvcResult buyerAResult = mvc.perform(post("/api/customers")
                        .header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, managerA.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Cliente Asistido A",
                                  "email": "asistido-%s@tienda-a.test"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn();
        UUID buyerAId = UUID.fromString(
                mapper.readTree(buyerAResult.getResponse().getContentAsString()).path("id").asText());

        MvcResult buyerBResult = mvc.perform(post("/api/customers")
                        .header("Host", HOST_B)
                        .with(jwtFor(TENANT_B, managerB.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "fullName": "Cliente Tienda B",
                                  "email": "cliente-%s@tienda-b.test"
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn();
        UUID buyerBId = UUID.fromString(
                mapper.readTree(buyerBResult.getResponse().getContentAsString()).path("id").asText());

        // Manager A can create, modify, read, and checkout an assisted cart for Buyer A (different from managerA.id)
        mvc.perform(get("/api/carts").param("customerId", buyerAId.toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, managerA.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(buyerAId.toString()));

        MvcResult updatedCart = mvc.perform(put("/api/carts/items")
                        .header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, managerA.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":\"" + buyerAId + "\",\"productId\":\"" + product.id()
                                + "\",\"variantId\":\"" + product.variantId() + "\",\"quantity\":2}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(25.00))
                .andReturn();
        String assistedCartId = mapper.readTree(updatedCart.getResponse().getContentAsString()).path("id").asText();

        mvc.perform(get("/api/carts/{cartId}", assistedCartId)
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, managerA.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(buyerAId.toString()));

        MvcResult checkedOut = mvc.perform(post("/api/carts/checkout")
                        .param("customerId", buyerAId.toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, managerA.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHECKED_OUT"))
                .andExpect(jsonPath("$.orderId").isNotEmpty())
                .andReturn();
        String orderId = mapper.readTree(checkedOut.getResponse().getContentAsString()).path("orderId").asText();

        mvc.perform(get("/api/orders/{orderId}", orderId)
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, managerA.keycloakId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerId").value(buyerAId.toString()))
                .andExpect(jsonPath("$.total").value(25.00));

        // Manager A cannot manage carts for a customer of Tenant B or an unknown UUID
        mvc.perform(get("/api/carts").param("customerId", buyerBId.toString())
                        .header("Host", HOST_A).with(jwtFor(TENANT_A, managerA.keycloakId())))
                .andExpect(status().isForbidden());

        mvc.perform(put("/api/carts/items")
                        .header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, managerA.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":\"" + UUID.randomUUID() + "\",\"productId\":\"" + product.id()
                                + "\",\"variantId\":\"" + product.variantId() + "\",\"quantity\":1}"))
                .andExpect(status().isForbidden());
    }

    private String upsertItem(Customer customer, ProductFixture product, int quantity) throws Exception {
        MvcResult result = mvc.perform(put("/api/carts/items").header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(itemBody(customer, product, quantity)))
                .andExpect(status().isOk())
                .andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).path("id").asText();
    }

    private String itemBody(Customer customer, ProductFixture product, int quantity) {
        return "{\"customerId\":\"" + customer.id() + "\",\"productId\":\"" + product.id()
                + "\",\"variantId\":\"" + product.variantId() + "\",\"quantity\":" + quantity + "}";
    }

    private ProductFixture createProductWithVariant(Customer customer) throws Exception {
        MvcResult result = mvc.perform(post("/api/products").header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sku\":\"CART-" + UUID.randomUUID()
                                + "\",\"name\":\"Cart test product\",\"basePrice\":10.00,"
                                + "\"variants\":[{\"sku\":\"CVAR-" + UUID.randomUUID()
                                + "\",\"name\":\"Large\",\"priceAdjustment\":2.50}]}"))
                .andExpect(status().isCreated()).andReturn();
        var json = mapper.readTree(result.getResponse().getContentAsString());
        UUID productId = UUID.fromString(json.path("id").asText());
        mvc.perform(put("/api/products/{productId}", productId).header("Host", HOST_A)
                        .with(jwtFor(TENANT_A, customer.keycloakId()))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Cart test product\",\"basePrice\":10.00,\"status\":\"ACTIVE\"}"))
                .andExpect(status().isOk());
        return new ProductFixture(productId,
                UUID.fromString(json.path("variants").get(0).path("id").asText()));
    }

    private Customer createCustomer(String tenantId, String prefix) {
        String suffix = UUID.randomUUID().toString();
        TenantContext.setCurrentTenantId(tenantId);
        try {
            User user = identities.saveUser(new User(tenantId, prefix + "-" + suffix,
                    prefix + "-" + suffix, prefix + "-" + suffix + "@example.test", Instant.now()));
            return new Customer(user.getId(), user.getKeycloakId());
        } finally {
            TenantContext.clear();
        }
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor jwtFor(
            String tenantId, String keycloakId) {
        return jwt().jwt(token -> token.subject(keycloakId).claim("tenant_id", tenantId))
                .authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority(
                        "ROLE_STORE_MANAGER"));
    }

    private org.springframework.test.web.servlet.request.RequestPostProcessor jwtForCustomer(
            String tenantId, String keycloakId) {
        return jwt().jwt(token -> token.subject(keycloakId).claim("tenant_id", tenantId));
    }

    private void adjustStock(String tenantId, UUID productId, UUID variantId, int delta) {
        TenantContext.setCurrentTenantId(tenantId);
        try {
            stock.adjustStock(productId, variantId, delta, "Cart checkout test stock");
        } finally {
            TenantContext.clear();
        }
    }

    private void awaitStock(Customer customer, UUID productId, UUID variantId) throws Exception {
        for (int attempt = 0; attempt < 50; attempt++) {
            var request = get("/api/stock/{productId}", productId).header("Host", HOST_A)
                    .with(jwtFor(TENANT_A, customer.keycloakId()));
            if (variantId != null) request.param("variantId", variantId.toString());
            if (mvc.perform(request).andReturn().getResponse().getStatus() == 200) return;
            Thread.sleep(100);
        }
        var request = get("/api/stock/{productId}", productId).header("Host", HOST_A)
                .with(jwtFor(TENANT_A, customer.keycloakId()));
        if (variantId != null) request.param("variantId", variantId.toString());
        mvc.perform(request).andExpect(status().isOk());
    }

    private TenantConfig tenant(String id, String host) {
        return new TenantConfig(id, id, List.of(host), DeploymentMode.SHARED_DB,
                null, "test", TenantStatus.ACTIVE, Map.of(
                        "catalog", true,
                        "inventory", true,
                        "orders", true));
    }

    private record Customer(UUID id, String keycloakId) { }

    private record ProductFixture(UUID id, UUID variantId) { }
}
