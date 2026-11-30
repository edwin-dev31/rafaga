package com.rafaga.backend.billing.infrastructure.resend;

import com.rafaga.backend.billing.domain.model.enums.NotificationType;
import java.text.NumberFormat;
import java.util.Locale;
import java.util.Objects;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

@Component
public class BillingEmailTemplateRenderer {

    private static final Locale COLOMBIA = Locale.of("es", "CO");

    public RenderedEmail render(NotificationType type, BillingEmailContext ctx) {
        Objects.requireNonNull(type, "notificationType must not be null");
        Objects.requireNonNull(ctx, "context must not be null");

        String formattedAmount = formatCop(ctx.getAmountCop());
        return switch (type) {
            case DEVELOPMENT_FIRST_REQUEST -> renderPaymentRequest(
                    "Primer pago desarrollo inicial — " + ctx.getTenantName(),
                    "Hola " + ctx.getTenantName() + ", te compartimos el enlace para realizar el primer pago del desarrollo inicial.",
                    ctx,
                    formattedAmount);
            case DEVELOPMENT_SECOND_REQUEST -> renderPaymentRequest(
                    "Segundo pago desarrollo inicial — " + ctx.getTenantName(),
                    "Hola " + ctx.getTenantName() + ", te compartimos el enlace para realizar el segundo pago del desarrollo inicial.",
                    ctx,
                    formattedAmount);
            case MONTHLY_CHARGE_REQUEST -> renderPaymentRequest(
                    "Cobro mensual Ráfaga — " + ctx.getConcept(),
                    "Hola " + ctx.getTenantName() + ", ya está disponible tu enlace de pago para la mensualidad de Ráfaga.",
                    ctx,
                    formattedAmount);
            case DUE_DAY_REMINDER -> renderPaymentRequest(
                    "Recordatorio de vencimiento hoy — " + ctx.getConcept(),
                    "Hola " + ctx.getTenantName() + ", hoy vence tu cobro pendiente en Ráfaga. Puedes pagarlo usando el enlace vigente.",
                    ctx,
                    formattedAmount);
            case OVERDUE_INTERNAL_ALERT -> renderInternalAlert(
                    "[ALERTA MORA] Cobro vencido — " + ctx.getTenantName(),
                    "El siguiente cobro superó su fecha de vencimiento y día de gracia (pasó a OVERDUE).",
                    ctx,
                    formattedAmount);
            case PAYMENT_CONFIRMATION -> renderConfirmation(ctx, formattedAmount);
            case PAYMENT_DISCREPANCY_ALERT -> renderInternalAlert(
                    "[ALERTA DISCREPANCIA] Anomalía en webhook de pago — " + ctx.getTenantName(),
                    "Se detectó una discrepancia al conciliar un evento de pago. Revisar manualmente.",
                    ctx,
                    formattedAmount);
        };
    }

    private RenderedEmail renderPaymentRequest(
            String subject,
            String intro,
            BillingEmailContext ctx,
            String amount) {
        String dueText = ctx.getDueDate() != null ? ctx.getDueDate().toString() : "N/A";
        String url = safe(ctx.getPaymentUrl());
        String html = """
                <p>%s</p>
                <ul>
                  <li><strong>Concepto:</strong> %s</li>
                  <li><strong>Valor:</strong> %s</li>
                  <li><strong>Fecha de vencimiento:</strong> %s</li>
                  <li><strong>Referencia:</strong> %s</li>
                </ul>
                <p><a href="%s">Pagar ahora</a></p>
                """.formatted(
                esc(intro), esc(ctx.getConcept()), esc(amount), esc(dueText), esc(ctx.getReference()), esc(url));
        String text = """
                %s

                Concepto: %s
                Valor: %s
                Fecha de vencimiento: %s
                Referencia: %s
                Enlace de pago: %s
                """.formatted(intro, safe(ctx.getConcept()), amount, dueText, safe(ctx.getReference()), url);
        return new RenderedEmail(subject, html, text);
    }

    private RenderedEmail renderConfirmation(BillingEmailContext ctx, String amount) {
        String subject = "Confirmación de pago recibido — " + ctx.getConcept();
        String intro = "Hola " + ctx.getTenantName() + ", confirmamos la recepción exitosa de tu pago en Ráfaga.";
        String html = """
                <p>%s</p>
                <ul>
                  <li><strong>Concepto:</strong> %s</li>
                  <li><strong>Valor pagado:</strong> %s</li>
                  <li><strong>Referencia:</strong> %s</li>
                </ul>
                """.formatted(esc(intro), esc(ctx.getConcept()), esc(amount), esc(ctx.getReference()));
        String text = """
                %s

                Concepto: %s
                Valor pagado: %s
                Referencia: %s
                """.formatted(intro, safe(ctx.getConcept()), amount, safe(ctx.getReference()));
        return new RenderedEmail(subject, html, text);
    }

    private RenderedEmail renderInternalAlert(
            String subject,
            String intro,
            BillingEmailContext ctx,
            String amount) {
        String dueText = ctx.getDueDate() != null ? ctx.getDueDate().toString() : "N/A";
        String detail = safe(ctx.getDetailNote());
        String html = """
                <p>%s</p>
                <ul>
                  <li><strong>Tenant:</strong> %s (%s)</li>
                  <li><strong>Concepto:</strong> %s</li>
                  <li><strong>Valor:</strong> %s</li>
                  <li><strong>Vencimiento:</strong> %s</li>
                  <li><strong>Referencia:</strong> %s</li>
                  <li><strong>Detalle:</strong> %s</li>
                </ul>
                """.formatted(
                esc(intro), esc(ctx.getTenantName()), esc(ctx.getTenantId()),
                esc(ctx.getConcept()), esc(amount), esc(dueText), esc(ctx.getReference()), esc(detail));
        String text = """
                %s

                Tenant: %s (%s)
                Concepto: %s
                Valor: %s
                Vencimiento: %s
                Referencia: %s
                Detalle: %s
                """.formatted(
                intro, safe(ctx.getTenantName()), safe(ctx.getTenantId()),
                safe(ctx.getConcept()), amount, dueText, safe(ctx.getReference()), detail);
        return new RenderedEmail(subject, html, text);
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
