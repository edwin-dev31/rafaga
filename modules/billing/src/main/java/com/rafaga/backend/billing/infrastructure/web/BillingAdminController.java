package com.rafaga.backend.billing.infrastructure.web;

import com.rafaga.backend.billing.application.command.ActivateSubscriptionCommand;
import com.rafaga.backend.billing.application.command.ChargeFilterCommand;
import com.rafaga.backend.billing.application.command.PaymentHistoryFilterCommand;
import com.rafaga.backend.billing.application.command.RequestDevelopmentChargeCommand;
import com.rafaga.backend.billing.application.command.UpdateBillingSettingsCommand;
import com.rafaga.backend.billing.application.command.UpsertBillingProfileCommand;
import com.rafaga.backend.billing.application.dto.BillingChargeDetailDto;
import com.rafaga.backend.billing.application.dto.BillingChargeDto;
import com.rafaga.backend.billing.application.dto.BillingProfileDetailDto;
import com.rafaga.backend.billing.application.dto.BillingProfileSummaryDto;
import com.rafaga.backend.billing.application.dto.BillingSettingsDto;
import com.rafaga.backend.billing.application.dto.result.NotificationResendResultDto;
import com.rafaga.backend.billing.application.service.BillingProfileService;
import com.rafaga.backend.billing.application.service.BillingSettingsService;
import com.rafaga.backend.billing.application.service.ChargeManagementService;
import com.rafaga.backend.billing.application.service.DevelopmentBillingService;
import com.rafaga.backend.billing.application.service.SubscriptionBillingService;
import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.model.enums.ChargeStatus;
import com.rafaga.backend.billing.domain.model.enums.ChargeType;
import com.rafaga.backend.billing.domain.model.enums.SubscriptionStatus;
import com.rafaga.backend.billing.infrastructure.web.request.ActivateSubscriptionRequest;
import com.rafaga.backend.billing.infrastructure.web.request.CancelChargeRequest;
import com.rafaga.backend.billing.infrastructure.web.request.MarkChargePaidRequest;
import com.rafaga.backend.billing.infrastructure.web.request.RequestDevelopmentChargeRequest;
import com.rafaga.backend.billing.infrastructure.web.request.UpdateBillingSettingsRequest;
import com.rafaga.backend.billing.infrastructure.web.request.UpsertBillingProfileRequest;
import com.rafaga.backend.common.application.PageResponse;
import com.rafaga.backend.payments.spi.model.PaymentProvider;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/billing")
@PreAuthorize("hasRole('SUPER_ADMIN')")
@RequiredArgsConstructor
public class BillingAdminController {

    private final BillingSettingsService settingsService;
    private final BillingProfileService profileService;
    private final DevelopmentBillingService developmentBillingService;
    private final SubscriptionBillingService subscriptionBillingService;
    private final ChargeManagementService chargeManagementService;

    @GetMapping("/settings")
    public BillingSettingsDto getSettings() {
        return settingsService.getSettings();
    }

    @PutMapping("/settings")
    public BillingSettingsDto updateSettings(
            @Valid @RequestBody UpdateBillingSettingsRequest request,
            Authentication authentication) {
        PaymentProvider provider = PaymentProvider.fromCode(request.defaultPaymentProvider())
                .orElseThrow(() -> new BillingException(
                        BillingErrorCode.BILLING_PAYMENT_PROVIDER_UNSUPPORTED,
                        "Unsupported payment provider: " + request.defaultPaymentProvider()));

        UpdateBillingSettingsCommand command = UpdateBillingSettingsCommand.builder()
                .defaultPaymentProvider(provider)
                .defaultDevFirstPercent(request.defaultDevFirstPercent())
                .defaultDevSecondPercent(request.defaultDevSecondPercent())
                .defaultDevFirstDueDays(request.defaultDevFirstDueDays())
                .defaultDevSecondDueDays(request.defaultDevSecondDueDays())
                .monthlyReminderDaysBefore(request.monthlyReminderDaysBefore())
                .monthlySendDueDayReminder(request.monthlySendDueDayReminder())
                .monthlyGraceDays(request.monthlyGraceDays())
                .internalAlertEmails(request.internalAlertEmails())
                .senderEmail(request.senderEmail())
                .timezone(request.timezone())
                .planDefaults(request.planDefaults())
                .build();
        return settingsService.updateSettings(command, extractActor(authentication));
    }

    @GetMapping("/profiles")
    public PageResponse<BillingProfileSummaryDto> listProfiles(
            @RequestParam(name = "subscriptionStatus", required = false) SubscriptionStatus subscriptionStatus,
            @RequestParam(name = "hasOverdue", required = false) Boolean hasOverdue,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        return PageResponse.slice(profileService.listProfiles(subscriptionStatus, hasOverdue), page, size);
    }

    @GetMapping("/profiles/{tenantId}")
    public BillingProfileDetailDto getProfile(@PathVariable("tenantId") String tenantId) {
        return profileService.getProfileDetail(tenantId);
    }

    @PutMapping("/profiles/{tenantId}")
    public BillingProfileDetailDto upsertProfile(
            @PathVariable("tenantId") String tenantId,
            @Valid @RequestBody UpsertBillingProfileRequest request,
            Authentication authentication) {
        UpsertBillingProfileCommand command = UpsertBillingProfileCommand.builder()
                .billingEmail(request.billingEmail())
                .developmentTotalCop(request.developmentTotalCop())
                .developmentFirstCop(request.developmentFirstCop())
                .developmentSecondCop(request.developmentSecondCop())
                .monthlyAmountCop(request.monthlyAmountCop())
                .notes(request.notes())
                .build();
        return profileService.upsertProfile(tenantId, command, extractActor(authentication));
    }

    @PostMapping("/profiles/{tenantId}/development/first")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingChargeDto requestFirstDevelopmentCharge(
            @PathVariable("tenantId") String tenantId,
            @Valid @RequestBody(required = false) RequestDevelopmentChargeRequest request,
            Authentication authentication) {
        RequestDevelopmentChargeCommand cmd = toDevCommand(request);
        return developmentBillingService.requestFirstInstallment(tenantId, cmd, extractActor(authentication));
    }

    @PostMapping("/profiles/{tenantId}/development/second")
    @ResponseStatus(HttpStatus.CREATED)
    public BillingChargeDto requestSecondDevelopmentCharge(
            @PathVariable("tenantId") String tenantId,
            @Valid @RequestBody(required = false) RequestDevelopmentChargeRequest request,
            Authentication authentication) {
        RequestDevelopmentChargeCommand cmd = toDevCommand(request);
        return developmentBillingService.requestSecondInstallment(tenantId, cmd, extractActor(authentication));
    }

    @PostMapping("/profiles/{tenantId}/subscription/activate")
    public BillingProfileDetailDto activateSubscription(
            @PathVariable("tenantId") String tenantId,
            @Valid @RequestBody ActivateSubscriptionRequest request,
            Authentication authentication) {
        ActivateSubscriptionCommand cmd = new ActivateSubscriptionCommand(
                request.monthlyAmountCop(),
                request.firstBillingDate(),
                request.billingDayOfMonth());
        return subscriptionBillingService.activate(tenantId, cmd, extractActor(authentication));
    }

    @PostMapping("/profiles/{tenantId}/subscription/deactivate")
    public BillingProfileDetailDto deactivateSubscription(
            @PathVariable("tenantId") String tenantId,
            Authentication authentication) {
        return subscriptionBillingService.deactivate(tenantId, extractActor(authentication));
    }

    @GetMapping("/charges")
    public PageResponse<BillingChargeDto> listCharges(
            @RequestParam(name = "tenantId", required = false) String tenantId,
            @RequestParam(name = "type", required = false) ChargeType type,
            @RequestParam(name = "status", required = false) ChargeStatus status,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        ChargeFilterCommand filter = new ChargeFilterCommand(tenantId, type, status);
        return PageResponse.slice(chargeManagementService.listCharges(filter), page, size);
    }

    @GetMapping("/charges/{chargeId}")
    public BillingChargeDetailDto getChargeDetail(@PathVariable("chargeId") UUID chargeId) {
        return chargeManagementService.getChargeDetail(chargeId);
    }

    @PostMapping("/charges/{chargeId}/resend")
    public NotificationResendResultDto resendCharge(
            @PathVariable("chargeId") UUID chargeId,
            Authentication authentication) {
        return chargeManagementService.resendChargeLink(chargeId, extractActor(authentication));
    }

    @PostMapping("/charges/{chargeId}/cancel")
    public BillingChargeDto cancelCharge(
            @PathVariable("chargeId") UUID chargeId,
            @Valid @RequestBody(required = false) CancelChargeRequest request,
            Authentication authentication) {
        String reason = request != null ? request.reason() : null;
        return chargeManagementService.cancelCharge(chargeId, reason, extractActor(authentication));
    }

    @PostMapping("/charges/{chargeId}/mark-paid")
    public BillingChargeDto markChargePaid(
            @PathVariable("chargeId") UUID chargeId,
            @Valid @RequestBody(required = false) MarkChargePaidRequest request,
            Authentication authentication) {
        String method = request != null ? request.paymentMethodType() : null;
        String externalRef = request != null ? request.externalReference() : null;
        boolean sendEmail = request != null && Boolean.TRUE.equals(request.sendConfirmationEmail());
        return chargeManagementService.markChargePaid(
                chargeId, method, externalRef, sendEmail, extractActor(authentication));
    }

    @GetMapping("/payments")
    public PageResponse<BillingChargeDto> listPayments(
            @RequestParam(name = "tenantId", required = false) String tenantId,
            @RequestParam(name = "from", required = false) LocalDate from,
            @RequestParam(name = "to", required = false) LocalDate to,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "20") int size) {
        PaymentHistoryFilterCommand filter = new PaymentHistoryFilterCommand(tenantId, from, to);
        return PageResponse.slice(chargeManagementService.listPayments(filter), page, size);
    }

    private static RequestDevelopmentChargeCommand toDevCommand(RequestDevelopmentChargeRequest request) {
        if (request == null) {
            return new RequestDevelopmentChargeCommand(null, null);
        }
        return new RequestDevelopmentChargeCommand(request.amountCop(), request.dueDate());
    }

    private static String extractActor(Authentication authentication) {
        if (authentication == null) {
            return "unknown";
        }
        if (authentication.getPrincipal() instanceof Jwt jwt) {
            String email = jwt.getClaimAsString("email");
            if (email != null && !email.isBlank()) {
                return email;
            }
            String sub = jwt.getSubject();
            if (sub != null && !sub.isBlank()) {
                return sub;
            }
        }
        return authentication.getName() != null ? authentication.getName() : "unknown";
    }
}
