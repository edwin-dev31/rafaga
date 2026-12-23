package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.common.application.ApiError;
import com.rafaga.backend.tenant.application.service.TenantSettingsService;
import com.rafaga.backend.tenant.application.service.TenantSettingsService.TenantSettingsView;
import com.rafaga.backend.tenant.application.service.TenantSettingsService.UpdateCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tenant/settings")
public class TenantSettingsController {
    private final TenantSettingsService service;

    public TenantSettingsController(TenantSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public TenantSettingsView get() {
        return service.getCurrentSettings();
    }

    @PutMapping
    public TenantSettingsView update(@Valid @RequestBody UpdateTenantSettingsRequest request) {
        return service.updateCurrentSettings(new UpdateCommand(
                request.displayName(),
                request.currency(),
                request.timezone(),
                request.contactEmail(),
                request.contactPhone(),
                request.whatsappNumber(),
                request.address(),
                request.primaryColor(),
                request.accentColor(),
                request.instagramUrl(),
                request.facebookUrl(),
                request.tiktokUrl()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    ApiError badRequest(IllegalArgumentException ex) {
        return ApiError.of("BAD_REQUEST", ex.getMessage());
    }

    public record UpdateTenantSettingsRequest(
            @Size(max = 150) String displayName,
            @Size(max = 3) String currency,
            @Size(max = 64) String timezone,
            @Email @Size(max = 255) String contactEmail,
            @Size(max = 50) String contactPhone,
            @Size(max = 50) String whatsappNumber,
            @Size(max = 500) String address,
            @Size(max = 7) String primaryColor,
            @Size(max = 7) String accentColor,
            @Size(max = 255) String instagramUrl,
            @Size(max = 255) String facebookUrl,
            @Size(max = 255) String tiktokUrl) {
        public UpdateTenantSettingsRequest(
                String displayName,
                String currency,
                String timezone,
                String contactEmail,
                String contactPhone,
                String whatsappNumber,
                String address,
                String primaryColor,
                String accentColor) {
            this(displayName, currency, timezone, contactEmail, contactPhone,
                    whatsappNumber, address, primaryColor, accentColor, null, null, null);
        }
    }
}
