package com.rafaga.backend.e2e;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
 * End-to-end FactusPay journey exercising real FactusPayPaymentGatewayClient,
 * real FactusPayWebhookVerifier, real BillingPublicPaymentController, and Flyway V31 schema
 * against an in-process stub HTTP server replicating FactusPay's official API contract.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FactusPayLifecycleE2ETest {

    private static final String FACTUS_WEBHOOK_KEY = "e2e_factus_pay_webhook_secret_key_32_chars";
    private static final String FACTUS_CHECKOUT_URL = "https://pay.e2e.rafaga.test";
    private static final Map<String, Long> CREATED_COLLECTIONS = new ConcurrentHashMap<>();
    private static HttpServer factusStubServer;

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private TenantRegistry tenants;

    @DynamicPropertySource
    static void registerFactusStub(DynamicPropertyRegistry registry) throws IOException {
        factusStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);

        factusStubServer.createContext("/v1/collections", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            ObjectMapper localMapper = new ObjectMapper();

            if ("POST".equalsIgnoreCase(method) && "/v1/collections".equals(path)) {
                String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                JsonNode reqJson = localMapper.readTree(reqBody);
                String ref = reqJson.path("reference_code").asString();
                long amount = reqJson.path("amount").asLong();
                CREATED_COLLECTIONS.put(ref, amount);
                String expiresIso = Instant.now().plusSeconds(3600).toString();
                String resp = """
                        {
                          "data": {
                            "reference_code": "%s",
                            "amount": %d,
                            "status": "ready",
                            "breb_key": "@E2EBREBKEY",
                            "created_at": "%s",
                            "qr_expires_at": "%s",
                            "collected_at": null,
                            "qr": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg=="
                          },
                          "status": "success",
                          "message": "Recaudo creado correctamente"
                        }
                        """.formatted(ref, amount, Instant.now().toString(), expiresIso);
                sendJson(exchange, 201, resp);
                return;
            }

            if ("GET".equalsIgnoreCase(method) && path.startsWith("/v1/collections/")) {
                String ref = path.substring("/v1/collections/".length());
                Long amount = CREATED_COLLECTIONS.get(ref);
                if (amount == null) {
                    sendJson(exchange, 404, "{\"status\":\"error\",\"message\":\"Recaudo no encontrado\",\"data\":null}");
                    return;
                }
                String expiresIso = Instant.now().plusSeconds(3600).toString();
                String resp = """
                        {
                          "data": {
                            "reference_code": "%s",
                            "amount": %d,
                            "status": "ready",
                            "breb_key": "@E2EBREBKEY",
                            "created_at": "%s",
                            "qr_expires_at": "%s",
                            "collected_at": null,
                            "qr": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg=="
                          },
                          "status": "success",
                          "message": "Recaudo encontrado"
                        }
                        """.formatted(ref, amount, Instant.now().toString(), expiresIso);
                sendJson(exchange, 200, resp);
                return;
            }

            sendJson(exchange, 404, "{\"message\":\"Not found\"}");
        });

        factusStubServer.createContext("/emails", exchange ->
                sendJson(exchange, 200, "{\"id\":\"resend-e2e-factus-1\"}"));

        factusStubServer.start();
        String stubBaseUrl = "http://127.0.0.1:" + factusStubServer.getAddress().getPort();

        registry.add("rafaga.billing.providers.factus-pay.base-url", () -> stubBaseUrl);
        registry.add("rafaga.billing.providers.factus-pay.checkout-base-url", () -> FACTUS_CHECKOUT_URL);
        registry.add("rafaga.billing.providers.factus-pay.api-token", () -> "1|e2e_factus_token");
        registry.add("rafaga.billing.providers.factus-pay.webhook-key", () -> FACTUS_WEBHOOK_KEY);
        registry.add("rafaga.billing.providers.factus-pay.qr-expiration-seconds", () -> "3600");
        registry.add("rafaga.billing.resend.base-url", () -> stubBaseUrl);
        registry.add("rafaga.billing.resend.api-key", () -> "re_test_e2e");
    }

    @AfterAll
    static void stopStubServer() {
        if (factusStubServer != null) {
            factusStubServer.stop(0);
        }
    }

    @Test
    void fullFactusPayChargePublicLookupQrAndWebhookFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String tenantId = "e2e-factus-" + suffix;
        String docNumber = "900" + suffix.replaceAll("[^0-9]", "1");
        tenants.register(new TenantConfig(
                tenantId,
                "Tienda Factus " + suffix,
                List.of("factus-" + suffix + ".e2e.test"),
                DeploymentMode.SHARED_DB,
                null,
                "starter",
                TenantStatus.ACTIVE,
                Map.of("catalog", true)));

        // 1. Switch default provider to FACTUS_PAY (and restore original provider in finally)
        MvcResult currentSettingsResult = mvc.perform(get("/api/admin/billing/settings").with(superAdmin()))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode currentSettings = mapper.readTree(currentSettingsResult.getResponse().getContentAsString());
        String originalProvider = currentSettings.path("defaultPaymentProvider").asString("WOMPI");

        try {
            updateDefaultProvider(currentSettings, "FACTUS_PAY");

            // 2. Upsert billing profile with customerDocumentNumber
        mvc.perform(put("/api/admin/billing/profiles/{tenantId}", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of(
                                "billingEmail", "pagos@" + suffix + ".test",
                                "customerDocumentNumber", docNumber,
                                "developmentTotalCop", 400000,
                                "developmentFirstCop", 100000,
                                "developmentSecondCop", 300000,
                                "monthlyAmountCop", 99900,
                                "notes", "E2E FactusPay profile"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.customerDocumentNumber").value(docNumber));

        // 3. Issue first development charge -> generates FactusPay collection & portal URL
        MvcResult chargeResult = mvc.perform(post("/api/admin/billing/profiles/{tenantId}/development/first", tenantId)
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.paymentProvider").value("FACTUS_PAY"))
                .andExpect(jsonPath("$.providerPaymentKey").value("@E2EBREBKEY"))
                .andReturn();

        JsonNode chargeJson = mapper.readTree(chargeResult.getResponse().getContentAsString());
        String reference = chargeJson.path("reference").asString();
        assertThat(chargeJson.path("providerPaymentUrl").asString()).isEqualTo(FACTUS_CHECKOUT_URL + "/" + reference);

        // 4. Public lookup by document number (unauthenticated)
        mvc.perform(post("/api/public/billing/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("identifier", docNumber))))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.charges[0].reference").value(reference))
                .andExpect(jsonPath("$.charges[0].amountCop").value(100000));

        // 5. Public payment info by reference (unauthenticated) -> returns QR + Bre-B key
        mvc.perform(get("/api/public/billing/charges/{reference}/payment-info", reference))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.paymentKey").value("@E2EBREBKEY"))
                .andExpect(jsonPath("$.qrCodeDataUri").value("data:image/png;base64,iVBORw0KGgoAAAANSUhEUg=="));

        // 6. Webhook with invalid key -> 401
        String webhookPayload = """
                {
                  "data": {
                    "reference_code": "%s",
                    "amount": 100000.0,
                    "status": "paid",
                    "created_at": "2026-12-21T15:00:00.000000Z",
                    "qr_expires_at": null,
                    "payer": {
                      "name": "Cliente E2E",
                      "document_type": "CC",
                      "document_number": "123456789"
                    },
                    "qr": null
                  }
                }
                """.formatted(reference);

        mvc.perform(post("/api/public/webhooks/billing/factus_pay")
                        .queryParam("key", "wrong_key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isUnauthorized());

        // 7. Webhook with valid key -> PROCESSED, then duplicate -> DUPLICATE
        mvc.perform(post("/api/public/webhooks/billing/factus_pay")
                        .queryParam("key", FACTUS_WEBHOOK_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("PROCESSED"));

        mvc.perform(post("/api/public/webhooks/billing/factus_pay")
                        .queryParam("key", FACTUS_WEBHOOK_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(webhookPayload))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("DUPLICATE"));

        // 8. Verify charge is now PAID and no longer appears in public lookup
        mvc.perform(get("/api/public/billing/charges/{reference}/payment-info", reference))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAID"));

        mvc.perform(post("/api/public/billing/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("identifier", docNumber))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.charges").isEmpty());
        } finally {
            updateDefaultProvider(currentSettings, originalProvider);
        }
    }

    private void updateDefaultProvider(JsonNode currentSettings, String provider) throws Exception {
        mvc.perform(put("/api/admin/billing/settings")
                        .with(superAdmin())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.ofEntries(
                                Map.entry("defaultPaymentProvider", provider),
                                Map.entry("defaultDevFirstPercent", currentSettings.path("defaultDevFirstPercent").asInt()),
                                Map.entry("defaultDevSecondPercent", currentSettings.path("defaultDevSecondPercent").asInt()),
                                Map.entry("defaultDevFirstDueDays", currentSettings.path("defaultDevFirstDueDays").asInt()),
                                Map.entry("defaultDevSecondDueDays", currentSettings.path("defaultDevSecondDueDays").asInt()),
                                Map.entry("monthlyReminderDaysBefore", currentSettings.path("monthlyReminderDaysBefore").asInt()),
                                Map.entry("monthlySendDueDayReminder", currentSettings.path("monthlySendDueDayReminder").asBoolean()),
                                Map.entry("monthlyGraceDays", currentSettings.path("monthlyGraceDays").asInt()),
                                Map.entry("internalAlertEmails", List.of("ops@rafaga.test")),
                                Map.entry("senderEmail", "facturacion@rafaga.test"),
                                Map.entry("timezone", "America/Bogota"),
                                Map.entry("planDefaults", Map.of(
                                        "starter", Map.of("developmentTotalCop", 499000, "monthlyAmountCop", 119900),
                                        "pro", Map.of("developmentTotalCop", 799000, "monthlyAmountCop", 219900),
                                        "enterprise", Map.of("developmentTotalCop", 1490000, "monthlyAmountCop", 449900)))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.defaultPaymentProvider").value(provider));
    }

    private static void sendJson(com.sun.net.httpserver.HttpExchange exchange, int statusCode, String json)
            throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(statusCode, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private static RequestPostProcessor superAdmin() {
        return jwt()
                .jwt(token -> token.subject("super-admin-e2e").claim("email", "admin@rafaga.test"))
                .authorities(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"));
    }
}
