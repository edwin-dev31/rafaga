package com.rafaga.backend.payments.provider.factuspay;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.payments.spi.exception.PaymentGatewayException;
import com.rafaga.backend.payments.spi.model.CreatePaymentLinkRequest;
import com.rafaga.backend.payments.spi.model.NormalizedTransactionStatus;
import com.rafaga.backend.payments.spi.model.PaymentCollectionStatus;
import com.rafaga.backend.payments.spi.model.PaymentGatewayCredentials;
import com.rafaga.backend.payments.spi.model.PaymentLinkResult;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class FactusPayPaymentGatewayClientTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;
    private FactusPayPaymentGatewayClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        client = new FactusPayPaymentGatewayClient(objectMapper);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void createsCollectionWithOfficialFactusPayContract() throws Exception {
        AtomicReference<String> capturedAuth = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        server.createContext("/v1/collections", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            capturedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = """
                    {
                      "data": {
                        "reference_code": "RFG-D1-20261221-3a1c9e10",
                        "amount": 150000,
                        "status": "ready",
                        "breb_key": "@FCWHUYLIV2MWUEUESTONH",
                        "created_at": "28-10-2026 08:03:04 PM",
                        "qr_expires_at": "28-10-2026 08:23:04 PM",
                        "collected_at": null,
                        "qr": "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg=="
                      },
                      "status": "success",
                      "message": "Recaudo creado correctamente"
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(201, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();

        PaymentGatewayCredentials credentials = credentialsForServer("https://pay.rafaga.app/");
        CreatePaymentLinkRequest request = new CreatePaymentLinkRequest(
                "Primer pago desarrollo - Tienda Demo",
                "Cobro 25% desarrollo inicial",
                15_000_000L,
                "COP",
                "RFG-D1-20261221-3a1c9e10",
                true,
                false,
                86400);

        PaymentLinkResult result = client.createPaymentLink(credentials, request);

        assertThat(result.provider()).isEqualTo(PaymentProvider.FACTUS_PAY);
        assertThat(result.providerPaymentLinkId()).isEqualTo("RFG-D1-20261221-3a1c9e10");
        assertThat(result.paymentUrl()).isEqualTo("https://pay.rafaga.app/RFG-D1-20261221-3a1c9e10");
        assertThat(result.paymentKey()).isEqualTo("@FCWHUYLIV2MWUEUESTONH");
        assertThat(result.qrCodeDataUri()).startsWith("data:image/png;base64,");
        assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-10-29T01:23:04Z"));
        assertThat(capturedAuth.get()).isEqualTo("Bearer 1|test_factus_token");

        JsonNode sentJson = objectMapper.readTree(capturedBody.get());
        assertThat(sentJson.path("reference_code").asString()).isEqualTo("RFG-D1-20261221-3a1c9e10");
        assertThat(sentJson.path("amount").asLong()).isEqualTo(150_000L);
        assertThat(sentJson.path("expiration").asInt()).isEqualTo(86400);
    }

    @Test
    void queriesCollectionStatusIncludingPayerAndIsoTimestamps() throws Exception {
        AtomicReference<String> capturedAuth = new AtomicReference<>();

        server.createContext("/v1/collections/RFG-M-202612-abcdef12", exchange -> {
            capturedAuth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] response = """
                    {
                      "data": {
                        "reference_code": "RFG-M-202612-abcdef12",
                        "amount": 219900.0,
                        "status": "paid",
                        "breb_key": "@FCWHUYLIV2MWUEUESTONH",
                        "created_at": "2026-12-01T15:00:00.000000Z",
                        "qr_expires_at": "2026-12-02T15:00:00.000000Z",
                        "collected_at": "2026-12-01T16:30:00.000000Z",
                        "payer": {
                          "name": "Juan Perez",
                          "document_type": "CC",
                          "document_number": "1234567890"
                        },
                        "qr": "data:image/png;base64,AAAA"
                      },
                      "status": "success",
                      "message": "Recaudo encontrado"
                    }
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();

        PaymentCollectionStatus status = client.getCollection(
                credentialsForServer("https://pay.rafaga.app"),
                "RFG-M-202612-abcdef12");

        assertThat(capturedAuth.get()).isEqualTo("Bearer 1|test_factus_token");
        assertThat(status.provider()).isEqualTo(PaymentProvider.FACTUS_PAY);
        assertThat(status.reference()).isEqualTo("RFG-M-202612-abcdef12");
        assertThat(status.status()).isEqualTo(NormalizedTransactionStatus.APPROVED);
        assertThat(status.amountInMinorUnits()).isEqualTo(21_990_000L);
        assertThat(status.currency()).isEqualTo("COP");
        assertThat(status.paymentKey()).isEqualTo("@FCWHUYLIV2MWUEUESTONH");
        assertThat(status.collectedAt()).isEqualTo(Instant.parse("2026-12-01T16:30:00Z"));
        assertThat(status.payerName()).isEqualTo("Juan Perez");
        assertThat(status.payerDocumentType()).isEqualTo("CC");
        assertThat(status.payerDocumentNumber()).isEqualTo("1234567890");
    }

    @Test
    void rejectsAmountOutsideFactusPayLimits() {
        PaymentGatewayCredentials credentials = credentialsForServer("https://pay.rafaga.app");

        CreatePaymentLinkRequest tooSmall = new CreatePaymentLinkRequest(
                "Cobro", "Cobro", 99_900L, "COP", "RFG-SMALL", true, false);
        CreatePaymentLinkRequest tooLarge = new CreatePaymentLinkRequest(
                "Cobro", "Cobro", 1_210_000_100L, "COP", "RFG-LARGE", true, false);

        assertThatThrownBy(() -> client.createPaymentLink(credentials, tooSmall))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("$1,000 COP");

        assertThatThrownBy(() -> client.createPaymentLink(credentials, tooLarge))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("$12,100,000 COP");
    }

    @Test
    void rejectsNonCopCurrencyOrMissingReference() {
        PaymentGatewayCredentials credentials = credentialsForServer("https://pay.rafaga.app");

        CreatePaymentLinkRequest usd = new CreatePaymentLinkRequest(
                "Cobro", "Cobro", 1_000_000L, "USD", "RFG-USD", true, false);
        CreatePaymentLinkRequest noRef = new CreatePaymentLinkRequest(
                "Cobro", "Cobro", 1_000_000L, "COP", " ", true, false);

        assertThatThrownBy(() -> client.createPaymentLink(credentials, usd))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("COP");

        assertThatThrownBy(() -> client.createPaymentLink(credentials, noRef))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("reference_code");
    }

    @Test
    void wrapsHttpErrorsIntoPaymentGatewayException() throws Exception {
        server.createContext("/v1/collections", exchange -> {
            byte[] response = "{\"message\":\"Unauthenticated\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(401, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();

        CreatePaymentLinkRequest request = new CreatePaymentLinkRequest(
                "Cobro", "Cobro", 15_000_000L, "COP", "RFG-ERR-01", true, false);

        assertThatThrownBy(() -> client.createPaymentLink(credentialsForServer("https://pay.rafaga.app"), request))
                .isInstanceOf(PaymentGatewayException.class)
                .hasMessageContaining("FactusPay");
    }

    private PaymentGatewayCredentials credentialsForServer(String checkoutBaseUrl) {
        return new PaymentGatewayCredentials(
                PaymentProvider.FACTUS_PAY,
                "http://127.0.0.1:" + server.getAddress().getPort(),
                checkoutBaseUrl,
                "1|test_factus_token",
                "webhook_secret_32_chars_minimum_001");
    }
}
