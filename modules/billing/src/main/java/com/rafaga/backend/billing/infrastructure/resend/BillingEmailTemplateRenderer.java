package com.rafaga.backend.billing.infrastructure.resend;

import com.rafaga.backend.billing.application.port.out.email.BillingEmailMessage;
import com.rafaga.backend.billing.application.port.out.email.BillingEmailTemplatePort;
import com.rafaga.backend.billing.application.port.out.email.EmailTemplateInput;
import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

@Component
public class BillingEmailTemplateRenderer implements BillingEmailTemplatePort {

    private static final Locale COLOMBIA = Locale.of("es", "CO");
    private static final String SENDER_DISPLAY_NAME = "Ráfaga Facturación";
    private static final String TEMPLATE_DIR = "templates/billing/";

    private static final Map<NotificationType, String> TEMPLATE_FILES = Map.of(
            NotificationType.DEVELOPMENT_FIRST_REQUEST, "development-first-request.html",
            NotificationType.DEVELOPMENT_SECOND_REQUEST, "development-second-request.html",
            NotificationType.MONTHLY_CHARGE_REQUEST, "monthly-charge-request.html",
            NotificationType.DUE_DAY_REMINDER, "due-day-reminder.html",
            NotificationType.OVERDUE_INTERNAL_ALERT, "overdue-internal-alert.html",
            NotificationType.PAYMENT_CONFIRMATION, "payment-confirmation.html",
            NotificationType.PAYMENT_DISCREPANCY_ALERT, "payment-discrepancy-alert.html");

    private final Map<NotificationType, String> templateCache = new ConcurrentHashMap<>();

    @Override
    public BillingEmailMessage render(EmailTemplateInput input) {
        Objects.requireNonNull(input, "input must not be null");
        BillingEmailContext ctx = BillingEmailContext.builder()
                .tenantId(input.getTenantId())
                .tenantName(input.getTenantName())
                .concept(input.getConcept())
                .amountCop(input.getAmountCop())
                .dueDate(input.getDueDate())
                .paymentUrl(input.getPaymentUrl())
                .reference(input.getReference())
                .detailNote(input.getDetailNote())
                .build();
        RenderedEmail rendered = render(input.getNotificationType(), ctx);
        return BillingEmailMessage.builder()
                .from(SENDER_DISPLAY_NAME + " <" + input.getSenderEmail() + ">")
                .recipients(input.getRecipients())
                .subject(rendered.subject())
                .htmlBody(rendered.htmlBody())
                .textBody(rendered.textBody())
                .idempotencyKey(input.getIdempotencyKey())
                .build();
    }

    public RenderedEmail render(NotificationType type, BillingEmailContext ctx) {
        Objects.requireNonNull(type, "notificationType must not be null");
        Objects.requireNonNull(ctx, "context must not be null");

        String formattedAmount = formatCop(ctx.getAmountCop());
        String subject = resolveSubject(type, ctx);
        String htmlBody = applyPlaceholders(loadHtmlTemplate(type), ctx, formattedAmount);
        String textBody = buildPlainText(subject, ctx, formattedAmount);
        return new RenderedEmail(subject, htmlBody, textBody);
    }

    private String loadHtmlTemplate(NotificationType type) {
        return templateCache.computeIfAbsent(type, key -> {
            String path = TEMPLATE_DIR + TEMPLATE_FILES.get(key);
            try {
                ClassPathResource resource = new ClassPathResource(path);
                return resource.getContentAsString(StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new IllegalStateException("Failed to load billing email template: " + path, ex);
            }
        });
    }

    private static String applyPlaceholders(String template, BillingEmailContext ctx, String formattedAmount) {
        String dueText = ctx.getDueDate() != null ? ctx.getDueDate().toString() : "N/A";
        return template
                .replace("{{tenantName}}", esc(ctx.getTenantName()))
                .replace("{{tenantId}}", esc(ctx.getTenantId()))
                .replace("{{concept}}", esc(ctx.getConcept()))
                .replace("{{amount}}", esc(formattedAmount))
                .replace("{{dueDate}}", esc(dueText))
                .replace("{{paymentUrl}}", esc(ctx.getPaymentUrl()))
                .replace("{{reference}}", esc(ctx.getReference()))
                .replace("{{detailNote}}", esc(ctx.getDetailNote()));
    }

    private static String resolveSubject(NotificationType type, BillingEmailContext ctx) {
        return switch (type) {
            case DEVELOPMENT_FIRST_REQUEST -> "Primer pago desarrollo inicial - " + safe(ctx.getTenantName());
            case DEVELOPMENT_SECOND_REQUEST -> "Segundo pago desarrollo inicial - " + safe(ctx.getTenantName());
            case MONTHLY_CHARGE_REQUEST -> "Cobro mensual Ráfaga - " + safe(ctx.getConcept());
            case DUE_DAY_REMINDER -> "Recordatorio de vencimiento hoy - " + safe(ctx.getConcept());
            case OVERDUE_INTERNAL_ALERT -> "[ALERTA MORA] Cobro vencido - " + safe(ctx.getTenantName());
            case PAYMENT_CONFIRMATION -> "Confirmación de pago recibido - " + safe(ctx.getConcept());
            case PAYMENT_DISCREPANCY_ALERT -> "[ALERTA DISCREPANCIA] Anomalía de pago - " + safe(ctx.getTenantName());
        };
    }

    private static String buildPlainText(String subject, BillingEmailContext ctx, String formattedAmount) {
        String dueText = ctx.getDueDate() != null ? ctx.getDueDate().toString() : "N/A";
        StringBuilder sb = new StringBuilder()
                .append(subject).append("\n\n")
                .append("Cliente: ").append(safe(ctx.getTenantName())).append('\n')
                .append("Concepto: ").append(safe(ctx.getConcept())).append('\n')
                .append("Valor: ").append(formattedAmount).append('\n')
                .append("Vencimiento: ").append(dueText).append('\n')
                .append("Referencia: ").append(safe(ctx.getReference())).append('\n');
        if (ctx.getPaymentUrl() != null && !ctx.getPaymentUrl().isBlank()) {
            sb.append("Enlace de pago: ").append(ctx.getPaymentUrl()).append('\n');
        }
        if (ctx.getDetailNote() != null && !ctx.getDetailNote().isBlank()) {
            sb.append("Detalle: ").append(ctx.getDetailNote()).append('\n');
        }
        return sb.toString();
    }

    public static String formatCop(long amountCop) {
        NumberFormat formatter = NumberFormat.getIntegerInstance(COLOMBIA);
        return "$" + formatter.format(amountCop) + " COP";
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    private static String esc(String value) {
        return HtmlUtils.htmlEscape(safe(value));
    }
}
