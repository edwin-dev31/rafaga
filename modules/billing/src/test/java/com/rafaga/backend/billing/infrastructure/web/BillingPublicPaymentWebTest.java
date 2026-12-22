package com.rafaga.backend.billing.infrastructure.web;

import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.billing.application.dto.PublicChargeLookupItemDto;
import com.rafaga.backend.billing.application.dto.PublicChargeLookupResponseDto;
import com.rafaga.backend.billing.application.dto.PublicPaymentInfoDto;
import com.rafaga.backend.billing.application.service.BillingPublicPaymentService;
import com.rafaga.backend.billing.application.service.automation.BillingWebhookService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class BillingPublicPaymentWebTest {

    private BillingPublicPaymentService publicPaymentService;
    private BillingWebhookService webhookService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        publicPaymentService = mock(BillingPublicPaymentService.class);
        webhookService = mock(BillingWebhookService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new BillingPublicPaymentController(publicPaymentService),
                        new BillingWebhookController(webhookService))
                .setControllerAdvice(new BillingExceptionHandler())
                .build();
    }

    @Test
    void returnsPublicPaymentInfoWithNoStoreCacheHeader() throws Exception {
        when(publicPaymentService.getPaymentInfo("RFG-M-202612-a1b2c3d4"))
                .thenReturn(PublicPaymentInfoDto.builder()
                        .reference("RFG-M-202612-a1b2c3d4")
                        .tenantName("Café Origen")
                        .concept("Suscripción mensual Ráfaga 2026-12 - Café Origen")
                        .amountCop(119_900L)
                        .currency("COP")
                        .issueDate(LocalDate.of(2026, 12, 1))
                        .dueDate(LocalDate.of(2026, 12, 4))
                        .status("PENDING")
                        .paymentProvider("FACTUS_PAY")
                        .paymentUrl("https://pay.rafaga.app/RFG-M-202612-a1b2c3d4")
                        .paymentKey("@BREB12345")
                        .qrCodeDataUri("data:image/png;base64,AAA=")
                        .qrExpiresAt(Instant.parse("2026-12-02T15:00:00Z"))
                        .build());

        mockMvc.perform(get("/api/public/billing/charges/RFG-M-202612-a1b2c3d4/payment-info"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.reference").value("RFG-M-202612-a1b2c3d4"))
                .andExpect(jsonPath("$.paymentProvider").value("FACTUS_PAY"))
                .andExpect(jsonPath("$.paymentKey").value("@BREB12345"))
                .andExpect(jsonPath("$.qrCodeDataUri").value("data:image/png;base64,AAA="));
    }

    @Test
    void looksUpPendingChargesByIdentifier() throws Exception {
        when(publicPaymentService.lookupPayableCharges("901234567"))
                .thenReturn(new PublicChargeLookupResponseDto(List.of(
                        PublicChargeLookupItemDto.builder()
                                .reference("RFG-D1-20261221-11223344")
                                .tenantName("Café Origen")
                                .concept("Primer pago desarrollo inicial - Café Origen")
                                .amountCop(124_750L)
                                .currency("COP")
                                .dueDate(LocalDate.of(2026, 12, 23))
                                .status("PENDING")
                                .paymentProvider("FACTUS_PAY")
                                .paymentUrl("https://pay.rafaga.app/RFG-D1-20261221-11223344")
                                .build())));

        mockMvc.perform(post("/api/public/billing/lookup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"901234567\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.charges[0].reference").value("RFG-D1-20261221-11223344"))
                .andExpect(jsonPath("$.charges[0].amountCop").value(124750));
    }

    @Test
    void passesQueryParamsToWebhookServiceAndReturns401OnInvalidKey() throws Exception {
        when(webhookService.processWebhook(
                        eq("factus_pay"),
                        anyMap(),
                        eq(java.util.Map.of("key", "valid-secret")),
                        eq("{\"data\":{\"status\":\"paid\"}}")))
                .thenReturn(WebhookProcessingResult.PROCESSED);

        mockMvc.perform(post("/api/public/webhooks/billing/factus_pay")
                        .queryParam("key", "valid-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"status\":\"paid\"}}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("PROCESSED"));

        when(webhookService.processWebhook(
                        eq("factus_pay"),
                        anyMap(),
                        eq(java.util.Map.of("key", "bad-secret")),
                        eq("{\"data\":{\"status\":\"paid\"}}")))
                .thenThrow(new BillingException(
                        BillingErrorCode.BILLING_WEBHOOK_INVALID_SIGNATURE,
                        "FactusPay webhook key verification failed"));

        mockMvc.perform(post("/api/public/webhooks/billing/factus_pay")
                        .queryParam("key", "bad-secret")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"data\":{\"status\":\"paid\"}}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("BILLING_WEBHOOK_INVALID_SIGNATURE"));
    }
}
