package com.rafaga.backend.infrastructure.alerts;

import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ResendOperationalAlertSenderTest {

    @Test
    void sendsEmailToResendApiWithAuthAndIdempotencyHeader() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setResendBaseUrl("https://api.resend.com");
        props.setResendApiKey("re_test_key");

        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer re_test_key"))
                .andExpect(header("Idempotency-Key", "ops-alert-1"))
                .andRespond(withSuccess("{\"id\":\"em_1\"}", MediaType.APPLICATION_JSON));

        ResendOperationalAlertSender sender = new ResendOperationalAlertSender(props, builder.build());
        sender.send(new OperationalAlertSender.AlertEmail(
                "Ráfaga <noreply@rafaga.app>",
                List.of("edwin@rafaga.app"),
                "[prod][CRITICAL] Test",
                "<p>Test</p>",
                "Test",
                "ops-alert-1"));

        server.verify();
    }

    @Test
    void skipsWhenApiKeyMissingAndSwallowsHttpFailures() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setResendApiKey("");
        ResendOperationalAlertSender sender = new ResendOperationalAlertSender(props, builder.build());
        sender.send(new OperationalAlertSender.AlertEmail(
                "noreply@rafaga.app", List.of("edwin@rafaga.app"), "Sub", "<p>x</p>", "x", "k-1"));
        server.verify();

        props.setResendApiKey("re_test_key");
        server.expect(requestTo("https://api.resend.com/emails")).andRespond(withServerError());
        sender.send(new OperationalAlertSender.AlertEmail(
                "noreply@rafaga.app", List.of("edwin@rafaga.app"), "Sub", "<p>x</p>", "x", "k-2"));
        server.verify();
    }
}
