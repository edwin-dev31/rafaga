package com.rafaga.backend.billing.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.application.dto.BillingChargeDetailDto;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.BillingProfileDetailDto;
import com.rafaga.backend.billing.application.dto.BillingProfileSummaryDto;
import com.rafaga.backend.billing.application.dto.BillingSettingsDto;
import com.rafaga.backend.billing.application.dto.result.NotificationResendResultDto;
import com.rafaga.backend.billing.application.dto.result.SchedulerRunResultDto;
import com.rafaga.backend.billing.application.service.BillingProfileService;
import com.rafaga.backend.billing.application.service.BillingSettingsService;
import com.rafaga.backend.billing.application.service.ChargeManagementService;
import com.rafaga.backend.billing.application.service.DevelopmentBillingService;
import com.rafaga.backend.billing.application.service.SubscriptionBillingService;
import com.rafaga.backend.billing.application.service.automation.BillingSchedulerService;
import com.rafaga.backend.billing.application.service.automation.BillingWebhookService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.BillingSettings;
import com.rafaga.backend.billing.domain.model.enums.WebhookProcessingResult;
import com.rafaga.backend.billing.domain.model.vo.PlanDefaultPricing;
import com.rafaga.backend.billing.infrastructure.security.BillingSchedulerHmacVerifier;
import com.rafaga.backend.billing.infrastructure.web.request.ActivateSubscriptionRequest;
import com.rafaga.backend.billing.infrastructure.web.request.BillingPageResponse;
import com.rafaga.backend.billing.infrastructure.web.request.CancelChargeRequest;
import com.rafaga.backend.billing.infrastructure.web.request.RequestDevelopmentChargeRequest;
import com.rafaga.backend.billing.infrastructure.web.request.UpdateBillingSettingsRequest;
import com.rafaga.backend.billing.infrastructure.web.request.UpsertBillingProfileRequest;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.Authentication;

class BillingWebLayerTest {

    @Test
    void exercisesAdminControllerEndpointsAndPagination() {
        BillingSettingsService settingsService = mock(BillingSettingsService.class);
        BillingProfileService profileService = mock(BillingProfileService.class);
        DevelopmentBillingService devService = mock(DevelopmentBillingService.class);
        SubscriptionBillingService subService = mock(SubscriptionBillingService.class);
        ChargeManagementService chargeService = mock(ChargeManagementService.class);

        BillingAdminController controller = new BillingAdminController(
                settingsService, profileService, devService, subService, chargeService);
        Authentication auth = new TestingAuthenticationToken("admin@rafaga.app", "n/a", "ROLE_SUPER_ADMIN");

        BillingSettingsDto settingsDto = BillingSettingsDto.from(BillingSettings.defaults(Instant.now()));
        when(settingsService.getSettings()).thenReturn(settingsDto);
        when(settingsService.updateSettings(any(), eq("admin@rafaga.app"))).thenReturn(settingsDto);
        when(profileService.listProfiles(null, null)).thenReturn(List.of(
                BillingProfileSummaryDto.builder().tenantId("t1").build()));
        when(profileService.getProfileDetail("t1")).thenReturn(BillingProfileDetailDto.builder().tenantId("t1").build());
        when(profileService.upsertProfile(eq("t1"), any(), eq("admin@rafaga.app")))
                .thenReturn(BillingProfileDetailDto.builder().tenantId("t1").build());
        when(devService.requestFirstInstallment(eq("t1"), any(), eq("admin@rafaga.app")))
                .thenReturn(BillingChargeDto.builder().tenantId("t1").build());
        when(devService.requestSecondInstallment(eq("t1"), any(), eq("admin@rafaga.app")))
                .thenReturn(BillingChargeDto.builder().tenantId("t1").build());
        when(subService.activate(eq("t1"), any(), eq("admin@rafaga.app")))
                .thenReturn(BillingProfileDetailDto.builder().tenantId("t1").build());
        when(subService.deactivate("t1", "admin@rafaga.app"))
                .thenReturn(BillingProfileDetailDto.builder().tenantId("t1").build());
        UUID chargeId = UUID.randomUUID();
        when(chargeService.listCharges(any())).thenReturn(List.of(BillingChargeDto.builder().id(chargeId).build()));
        when(chargeService.getChargeDetail(chargeId)).thenReturn(BillingChargeDetailDto.builder().id(chargeId).build());
        when(chargeService.resendChargeLink(chargeId, "admin@rafaga.app"))
                .thenReturn(new NotificationResendResultDto(UUID.randomUUID(), "SENT", Instant.now()));
        when(chargeService.cancelCharge(chargeId, "dup", "admin@rafaga.app"))
                .thenReturn(BillingChargeDto.builder().id(chargeId).status("CANCELLED").build());
        when(chargeService.listPayments(any())).thenReturn(List.of());

        assertThat(controller.getSettings()).isSameAs(settingsDto);
        assertThat(controller.updateSettings(new UpdateBillingSettingsRequest(
                "WOMPI", 25, 75, 2, 3, 3, true, 1,
                List.of("edwin@rafaga.app"), "facturacion@rafaga.app", "America/Bogota",
                Map.of("starter", new PlanDefaultPricing(499_000L, 119_900L))), auth)).isSameAs(settingsDto);
        assertThat(controller.listProfiles(null, null, 0, 20).totalElements()).isEqualTo(1);
        assertThat(controller.getProfile("t1").getTenantId()).isEqualTo("t1");
        assertThat(controller.upsertProfile("t1", new UpsertBillingProfileRequest(
                "p@t1.co", 499_000L, 124_750L, 374_250L, 119_900L, "n"), auth).getTenantId()).isEqualTo("t1");
        assertThat(controller.requestFirstDevelopmentCharge("t1", new RequestDevelopmentChargeRequest(null, null), auth)
                .getTenantId()).isEqualTo("t1");
        assertThat(controller.requestSecondDevelopmentCharge("t1", null, auth).getTenantId()).isEqualTo("t1");
        assertThat(controller.activateSubscription("t1", new ActivateSubscriptionRequest(
                119_900L, LocalDate.of(2026, 5, 15), 15), auth).getTenantId()).isEqualTo("t1");
        assertThat(controller.deactivateSubscription("t1", auth).getTenantId()).isEqualTo("t1");
        assertThat(controller.listCharges(null, null, null, 0, 20).content()).hasSize(1);
        assertThat(controller.getChargeDetail(chargeId).getId()).isEqualTo(chargeId);
        assertThat(controller.resendCharge(chargeId, auth).status()).isEqualTo("SENT");
        assertThat(controller.cancelCharge(chargeId, new CancelChargeRequest("dup"), auth).getStatus())
                .isEqualTo("CANCELLED");
        assertThat(controller.listPayments(null, null, null, 0, 20).totalPages()).isZero();
        assertThat(BillingPageResponse.of(List.of("a", "b", "c"), 1, 2).content()).containsExactly("c");
    }

    @Test
    void exercisesSchedulerWebhookControllersAndExceptionHandler() {
        BillingSchedulerHmacVerifier verifier = mock(BillingSchedulerHmacVerifier.class);
        BillingSchedulerService schedulerService = mock(BillingSchedulerService.class);
        SchedulerRunResultDto expected = new SchedulerRunResultDto(LocalDate.of(2026, 5, 12), 1, 0, 0, 0);
        when(schedulerService.runDailyCycle()).thenReturn(expected);

        BillingSchedulerController schedulerController = new BillingSchedulerController(verifier, schedulerService);
        assertThat(schedulerController.runDailyCycle("123", "sig", "{}")).isEqualTo(expected);
        verify(verifier).verify("123", "sig", "{}");

        BillingWebhookService webhookService = mock(BillingWebhookService.class);
        when(webhookService.processWebhook(eq("wompi"), any(), eq("{}"))).thenReturn(WebhookProcessingResult.PROCESSED);
        BillingWebhookController webhookController = new BillingWebhookController(webhookService);
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Event-Checksum", "abc");
        ResponseEntity<Map<String, String>> response = webhookController.receiveWebhook("wompi", headers, "{}");
        assertThat(response.getBody()).containsEntry("result", "PROCESSED");

        BillingExceptionHandler handler = new BillingExceptionHandler();
        ResponseEntity<Map<String, Object>> err = handler.handleBillingException(
                new BillingException(BillingErrorCode.BILLING_TENANT_NOT_FOUND, "missing"));
        assertThat(err.getStatusCode().value()).isEqualTo(404);
        assertThat(err.getBody()).containsEntry("code", "BILLING_TENANT_NOT_FOUND");
    }
}
