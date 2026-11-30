package com.rafaga.backend.payments.provider.wompi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class WompiPaymentGatewayClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer serverA;
    private HttpServer serverB;
    private WompiPaymentGatewayClient client;

    @BeforeEach
    void setUp() throws IOException {
        serverA = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        serverB = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        client = new WompiPaymentGatewayClient(objectMapper);
    }

    @AfterEach
    void tearDown() {
        serverA.stop(0);
        serverB.stop(0);
    }

    @Test
    void createsPaymentLinkWithOfficialWompiContract() throws Exception {
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        serverA.createContext("/v1/payment_links", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {
                      "data": {
                        "id": "3Z0Cfi",
                        "name": "Primer pago desarrollo - Tienda Demo",
                        "single_use": true,
                        "collect_shipping": false,
                        "currency": "COP",
                        "amount_in_cents": 12475000,
                        "status": "ACTIVE"
                      }
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        serverA.start();

        PaymentGatewayCredentials credentials = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "http://127.0.0.1:" + serverA.getAddress().getPort(),
                "https://checkout.wompi.co/l/",
                "prv_test_rafaga_key",
                "test_events_secret");

        CreatePaymentLinkRequest request = new CreatePaymentLinkRequest(
                "Primer pago desarrollo - Tienda Demo",
                "Cobro 25% desarrollo inicial",
                12_475_000L,
                "COP",
                "RFG-D1-20261130-3a1c9e10",
                true,
                false);

        PaymentLinkResult result = client.createPaymentLink(credentials, request);

        assertThat(result.provider()).isEqualTo(PaymentProvider.WOMPI);
        assertThat(result.providerPaymentLinkId()).isEqualTo("3Z0Cfi");
        assertThat(result.paymentUrl()).isEqualTo("https://checkout.wompi.co/l/3Z0Cfi");
        assertThat(capturedAuth.get()).isEqualTo("Bearer prv_test_rafaga_key");

        JsonNode sentJson = objectMapper.readTree(capturedBody.get());
        assertThat(sentJson.path("name").asString()).isEqualTo("Primer pago desarrollo - Tienda Demo");
        assertThat(sentJson.path("description").asString()).isEqualTo("Cobro 25% desarrollo inicial");
        assertThat(sentJson.path("single_use").asBoolean()).isTrue();
        assertThat(sentJson.path("collect_shipping").asBoolean()).isFalse();
        assertThat(sentJson.path("currency").asString()).isEqualTo("COP");
        assertThat(sentJson.path("amount_in_cents").asLong()).isEqualTo(12_475_000L);
        assertThat(sentJson.path("sku").asString()).isEqualTo("RFG-D1-20261130-3a1c9e10");
    }

    @Test
    void doesNotShareCredentialStateAcrossInvocations() {
        AtomicReference<String> authA = new AtomicReference<>();
        AtomicReference<String> authB = new AtomicReference<>();

        serverA.createContext("/v1/payment_links", exchange -> {
            authA.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = "{\"data\":{\"id\":\"link_platform_A\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        serverA.start();

        serverB.createContext("/v1/payment_links", exchange -> {
            authB.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = "{\"data\":{\"id\":\"link_tenant_B\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        serverB.start();

        PaymentGatewayCredentials credsA = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "http://127.0.0.1:" + serverA.getAddress().getPort(),
                "https://checkout.wompi.co/l",
                "prv_platform_A",
                "events_A");
        PaymentGatewayCredentials credsB = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "http://127.0.0.1:" + serverB.getAddress().getPort(),
                "https://checkout.custom.co/l",
                "prv_tenant_B",
                "events_B");

        CreatePaymentLinkRequest req = new CreatePaymentLinkRequest(
                "Cobro", "Detalle", 500_000L, "COP", "REF-1", true, false);

        PaymentLinkResult resultA = client.createPaymentLink(credsA, req);
        PaymentLinkResult resultB = client.createPaymentLink(credsB, req);

        assertThat(authA.get()).isEqualTo("Bearer prv_platform_A");
        assertThat(authB.get()).isEqualTo("Bearer prv_tenant_B");
        assertThat(resultA.paymentUrl()).isEqualTo("https://checkout.wompi.co/l/link_platform_A");
        assertThat(resultB.paymentUrl()).isEqualTo("https://checkout.custom.co/l/link_tenant_B");
    }

    @Test
    void rejectsReferenceExceedingWompiSkuMaxLength() {
        PaymentGatewayCredentials creds = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "https://sandbox.wompi.co",
                "https://checkout.wompi.co/l",
                "prv_test_123",
                "events_123");

        String tooLongSku = "A".repeat(37);
        CreatePaymentLinkRequest req = new CreatePaymentLinkRequest(
                "Cobro", "Detalle", 500_000L, "COP", tooLongSku, true, false);

        assertThatThrownBy(() -> client.createPaymentLink(creds, req))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("36");
    }

    @Test
    void wrapsWompiHttpErrorsInPaymentGatewayException() {
        serverA.createContext("/v1/payment_links", exchange -> {
            byte[] response = "{\"error\":{\"type\":\"INPUT_VALIDATION_ERROR\"}}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(422, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        serverA.start();

        PaymentGatewayCredentials creds = new PaymentGatewayCredentials(
                PaymentProvider.WOMPI,
                "http://127.0.0.1:" + serverA.getAddress().getPort(),
                "https://checkout.wompi.co/l",
                "prv_test_123",
                "events_123");

        CreatePaymentLinkRequest req = new CreatePaymentLinkRequest(
                "Cobro", "Detalle", 500_000L, "COP", "REF-ERR", true, false);

        assertThatThrownBy(() -> client.createPaymentLink(creds, req))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("Wompi");
    }
}
