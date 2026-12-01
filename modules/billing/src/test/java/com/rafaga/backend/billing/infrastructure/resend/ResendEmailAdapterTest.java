package com.rafaga.backend.billing.infrastructure.resend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.EmailDeliveryException;
import com.rafaga.backend.billing.application.port.out.email.EmailSendResult;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ResendEmailAdapterTest {

    private final ObjectMapper objectMapper = new ObjectMapper();
    private HttpServer server;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void sendsEmailWithBearerAuthAndIdempotencyKey() throws Exception {
        AtomicReference<String> auth = new AtomicReference<>();
        AtomicReference<String> idempotency = new AtomicReference<>();
        AtomicReference<String> body = new AtomicReference<>();

        server.createContext("/emails", exchange -> {
            auth.set(exchange.getRequestHeaders().getFirst("Authorization"));
            idempotency.set(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"id\":\"re_msg_123\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();

        BillingProperties props = new BillingProperties();
        props.getResend().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        props.getResend().setApiKey("re_test_key");

        ResendEmailAdapter adapter = new ResendEmailAdapter(props, objectMapper);
        BillingEmailMessage message = BillingEmailMessage.builder()
                .from("Ráfaga Facturación <facturacion@rafaga.app>")
                .recipients(List.of("pagos@demo.co"))
                .subject("Cobro mensual")
                .htmlBody("<img src=\"cid:logo-email\" /><p>Hola</p>")
                .textBody("Hola")
                .idempotencyKey("charge-1:MONTHLY:2026-05-12")
                .build();

        EmailSendResult result = adapter.send(message);

        assertThat(result.providerMessageId()).isEqualTo("re_msg_123");
        assertThat(auth.get()).isEqualTo("Bearer re_test_key");
        assertThat(idempotency.get()).isEqualTo("charge-1:MONTHLY:2026-05-12");

        JsonNode sent = objectMapper.readTree(body.get());
        assertThat(sent.path("from").asString()).isEqualTo("Ráfaga Facturación <facturacion@rafaga.app>");
        assertThat(sent.path("to").get(0).asString()).isEqualTo("pagos@demo.co");
        assertThat(sent.path("attachments").get(0).path("filename").asString()).isEqualTo("logo-email.png");
        assertThat(sent.path("attachments").get(0).path("content_id").asString()).isEqualTo("logo-email");
        assertThat(sent.path("attachments").get(0).path("content").asString()).isNotBlank();
    }

    @Test
    void wrapsResendHttpFailureInEmailDeliveryException() {
        server.createContext("/emails", exchange -> {
            byte[] response = "{\"message\":\"rate limit\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(429, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();

        BillingProperties props = new BillingProperties();
        props.getResend().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        props.getResend().setApiKey("re_test_key");

        ResendEmailAdapter adapter = new ResendEmailAdapter(props, objectMapper);
        BillingEmailMessage message = BillingEmailMessage.builder()
                .from("facturacion@rafaga.app")
                .recipients(List.of("pagos@demo.co"))
                .subject("Cobro")
                .htmlBody("<p>Hola</p>")
                .textBody("Hola")
                .idempotencyKey("key-429")
                .build();

        assertThatThrownBy(() -> adapter.send(message))
                .isInstanceOf(EmailDeliveryException.class);
    }

    @Test
    void rendersAllSevenNotificationTemplatesWithFormattedCop() {
        BillingEmailTemplateRenderer renderer = new BillingEmailTemplateRenderer();
        BillingEmailContext ctx = BillingEmailContext.builder()
                .tenantId("tienda-demo")
                .tenantName("Tienda Demo")
                .concept("Suscripción mensual 2026-05")
                .amountCop(119_900L)
                .dueDate(LocalDate.of(2026, 5, 15))
                .paymentUrl("https://checkout.wompi.co/l/abc")
                .reference("RFG-M-202605-abc")
                .detailNote("Superó día de gracia")
                .build();

        for (NotificationType type : NotificationType.values()) {
            RenderedEmail rendered = renderer.render(type, ctx);
            assertThat(rendered.subject()).isNotBlank();
            assertThat(rendered.htmlBody())
                    .contains("119.900")
                    .contains("COP")
                    .contains("cid:logo-email")
                    .doesNotContain("{{");
            assertThat(rendered.textBody()).contains("119.900").contains("COP");
        }
    }
}
