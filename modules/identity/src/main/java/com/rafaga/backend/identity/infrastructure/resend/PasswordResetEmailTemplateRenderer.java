package com.rafaga.backend.identity.infrastructure.resend;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

@Component
public class PasswordResetEmailTemplateRenderer {
    private static final String TEMPLATE_PATH = "templates/identity/password-reset.html";

    private volatile String cachedTemplate;

    public RenderedEmail render(String userName, String resetUrl, long expiresMinutes, String supportEmail) {
        String safeDisplayName = (userName == null || userName.isBlank()) ? "usuario" : userName.trim();
        String safeSupportEmail = (supportEmail == null || supportEmail.isBlank())
                ? "soporte@rafaga.app"
                : supportEmail.trim();

        String html = loadTemplate()
                .replace("{{userName}}", HtmlUtils.htmlEscape(safeDisplayName))
                .replace("{{resetUrl}}", HtmlUtils.htmlEscape(resetUrl))
                .replace("{{expiresMinutes}}", String.valueOf(expiresMinutes))
                .replace("{{supportEmail}}", HtmlUtils.htmlEscape(safeSupportEmail));

        String text = """
                Hola %s,

                Recibimos una solicitud para restablecer la contraseña de tu cuenta en Ráfaga.

                Abre el siguiente enlace de un solo uso (válido por %d minutos):
                %s

                Si no solicitaste este cambio, puedes ignorar este correo de forma segura.
                Si necesitas ayuda, escríbenos a %s.

                Equipo Ráfaga
                https://rafaga.app
                """.formatted(safeDisplayName, expiresMinutes, resetUrl, safeSupportEmail);

        return new RenderedEmail("Restablece tu contraseña - Ráfaga", html, text);
    }

    private String loadTemplate() {
        String cached = cachedTemplate;
        if (cached != null) {
            return cached;
        }
        try {
            String loaded = new ClassPathResource(TEMPLATE_PATH).getContentAsString(StandardCharsets.UTF_8);
            cachedTemplate = loaded;
            return loaded;
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load password reset email template: " + TEMPLATE_PATH, ex);
        }
    }

    public record RenderedEmail(String subject, String htmlBody, String textBody) {
    }
}
