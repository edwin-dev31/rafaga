package com.rafaga.backend.identity.infrastructure.resend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.rafaga.backend.identity.application.port.IdentityEmailSender;
import com.rafaga.backend.identity.infrastructure.config.PasswordResetProperties;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class ResendIdentityEmailAdapterTest {

    @Test
    void sendsHtmlEmailWithInlineLogoAndReplyToHeader() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        PasswordResetProperties props = new PasswordResetProperties();
        props.setResendBaseUrl("https://api.resend.com/");
        props.setResendApiKey("rk-live-123");

        ResendIdentityEmailAdapter adapter = new ResendIdentityEmailAdapter(props, builder.build());
        PasswordResetEmailTemplateRenderer renderer = new PasswordResetEmailTemplateRenderer();
        PasswordResetEmailTemplateRenderer.RenderedEmail rendered = renderer.render(
                "Ana", "https://dashboard.rafaga.app/restablecer-contrasena?token=abc", 15, "soporte@rafaga.app");

        server.expect(requestTo("https://api.resend.com/emails"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer rk-live-123"))
                .andExpect(header("Idempotency-Key", "idem-1"))
                .andExpect(jsonPath("$.from").value("Ráfaga <noreply@rafaga.app>"))
                .andExpect(jsonPath("$.reply_to").value("soporte@rafaga.app"))
                .andExpect(jsonPath("$.to[0]").value("ana@rafaga.app"))
                .andExpect(jsonPath("$.attachments[0].content_id").value("logo-email"))
                .andRespond(withSuccess("{\"id\":\"msg-1\"}", MediaType.APPLICATION_JSON));

        adapter.send(new IdentityEmailSender.IdentityEmailMessage(
                "Ráfaga <noreply@rafaga.app>",
                "soporte@rafaga.app",
                "ana@rafaga.app",
                rendered.subject(),
                rendered.htmlBody(),
                rendered.textBody(),
                "idem-1"));

        server.verify();
    }

    @Test
    void skipsSendingWhenApiKeyNotConfigured() {
        PasswordResetProperties props = new PasswordResetProperties();
        props.setResendApiKey(null);
        ResendIdentityEmailAdapter adapter = new ResendIdentityEmailAdapter(props, RestClient.builder().build());

        adapter.send(new IdentityEmailSender.IdentityEmailMessage(
                "Ráfaga <noreply@rafaga.app>", "soporte@rafaga.app", "ana@rafaga.app",
                "Subject", "<p>Hi</p>", "Hi", "idem-2"));
        assertThat(props.getResendApiKey()).isNull();
    }

    @Test
    void wrapsRestClientExceptionOnDeliveryFailure() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();

        PasswordResetProperties props = new PasswordResetProperties();
        props.setResendBaseUrl("https://api.resend.com");
        props.setResendApiKey("rk-live-123");

        ResendIdentityEmailAdapter adapter = new ResendIdentityEmailAdapter(props, builder.build());
        server.expect(requestTo("https://api.resend.com/emails"))
                .andRespond(withServerError());

        assertThatThrownBy(() -> adapter.send(new IdentityEmailSender.IdentityEmailMessage(
                "Ráfaga <noreply@rafaga.app>", null, "ana@rafaga.app",
                "Subject", "<p>Hi</p>", "Hi", "idem-3")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Resend");
    }
}
