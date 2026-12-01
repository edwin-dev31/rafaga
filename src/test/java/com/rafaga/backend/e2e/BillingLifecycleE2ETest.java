package com.rafaga.backend.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * End-to-end billing lifecycle journey exercising real WompiPaymentGatewayClient,
 * real ResendEmailAdapter, and real WompiWebhookVerifier against an in-process stub HTTP server.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BillingLifecycleE2ETest {

    private static final String EVENTS_SECRET = "e2e_wompi_events_secret";
    private static HttpServer externalStubServer;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TenantRegistry tenants;

    @DynamicPropertySource
    static void registerStubProviders(DynamicPropertyRegistry registry) throws IOException {
        externalStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        externalStubServer.createContext("/v1/payment_links", exchange -> {
            String linkId = "plink-" + UUID.randomUUID().toString().substring(0, 8);
            byte[] body = ("{\"data\":{\"id\":\"" + linkId + "\"}}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        externalStubServer.createContext("/emails", exchange -> {
            byte[] body = "{\"id\":\"resend-e2e-email-1\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        externalStubServer.start();
        String stubBaseUrl = "http://127.0.0.1:" + externalStubServer.getAddress().getPort();

        registry.add("rafaga.billing.providers.wompi.base-url", () -> stubBaseUrl);
        registry.add("rafaga.billing.providers.wompi.checkout-base-url", () -> "https://checkout.wompi.co/l");
        registry.add("rafaga.billing.providers.wompi.private-key", () -> "prv_test_e2e");
        registry.add("rafaga.billing.providers.wompi.events-secret", () -> EVENTS_SECRET);
        registry.add("rafaga.billing.resend.base-url", () -> stubBaseUrl);
        registry.add("rafaga.billing.resend.api-key", () -> "re_test_e2e");
    }

    @AfterAll
    static void stopStubServer() {
        if (externalStubServer != null) {
            externalStubServer.stop(0);
        }
    }

    @Test
    void fullDevelopmentChargeWebhookPaymentAndSubscriptionActivationFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String tenantId = "e2e-billing-" + suffix;
        tenants.register(new TenantConfig(
                tenantId,
                "Tienda Billing " + suffix,
                List.of("billing-" + suffix + ".e2e.test"),
                DeploymentMode.SHARED_DB,
                null,
                "starter",
                TenantStatus.ACTIVE,
                Map.of("catalog", true)));

        // 1. Upsert billing profile
        mvc.perform(put("/api/admin/billing/profiles/{tenantId}", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "billingEmail", "pagos@" + suffix + ".test",
                                "developmentTotalCop", 400000,
                                "developmentFirstCop", 100000,
                                "developmentSecondCop", 300000,
                                "monthlyAmountCop", 99900,
                                "notes", "E2E test profile"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(tenantId))
                .andExpect(jsonPath("$.subscriptionStatus").value("INACTIVE"));

        // 2. Request 1st development installment
        MvcResult firstChargeRes = mvc.perform(post("/api/admin/billing/profiles/{tenantId}/development/first", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.providerPaymentUrl").isNotEmpty())
                .andReturn();

        JsonNode chargeJson = mapper.readTree(firstChargeRes.getResponse().getContentAsString());
        String chargeId = chargeJson.path("id").asString();
        String providerLinkId = chargeJson.path("providerPaymentLinkId").asString();
        String reference = chargeJson.path("reference").asString();
        long amountCents = chargeJson.path("amountCop").asLong() * 100L;

        // 3. Deliver signed Wompi APPROVED webhook
        String txId = "wompi-tx-" + suffix;
        long timestamp = Instant.now().getEpochSecond();
        String checksum = sha256Hex(txId + "APPROVED" + amountCents + timestamp + EVENTS_SECRET);
        String webhookPayload = mapper.writeValueAsString(Map.of(
                "event", "transaction.updated",
                "timestamp", timestamp,
                "data", Map.of(
                        "transaction", Map.of(
                                "id", txId,
                                "status", "APPROVED",
                                "amount_in_cents", amountCents,
                                "currency", "COP",
                                "reference", reference,
                                "payment_link_id", providerLinkId)),
                "signature", Map.of(
                        "properties", List.of("transaction.id", "transaction.status", "transaction.amount_in_cents"),
                        "checksum", checksum)));

        mvc.perform(post("/api/public/webhooks/billing/wompi")
                        .header("X-Event-Checksum", checksum)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("PROCESSED"));

        // 4. Replaying the same webhook is idempotent
        mvc.perform(post("/api/public/webhooks/billing/wompi")
                        .header("X-Event-Checksum", checksum)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("DUPLICATE"));

        // 5. Charge is now PAID
        mvc.perform(get("/api/admin/billing/charges/{chargeId}", chargeId).with(superAdmin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));

        // 6. Activate monthly subscription
        MvcResult activated = mvc.perform(post("/api/admin/billing/profiles/{tenantId}/subscription/activate", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "monthlyAmountCop", 99900,
                                "firstBillingDate", LocalDate.now().plusDays(1).toString(),
                                "billingDayOfMonth", 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subscriptionStatus").value("ACTIVE"))
                .andReturn();
        assertThat(mapper.readTree(activated.getResponse().getContentAsString())
                .path("monthlyAmountCop").asLong()).isEqualTo(99900L);
    }

    private static String sha256Hex(String input) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(input.getBytes(StandardCharsets.UTF_8)));
    }

    private static RequestPostProcessor superAdmin() {
        return jwt()
                .jwt(j -> j.subject("super-admin-billing-e2e"))
                .authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"));
    }
}
