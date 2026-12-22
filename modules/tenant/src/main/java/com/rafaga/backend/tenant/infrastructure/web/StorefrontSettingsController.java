package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.tenant.application.service.TenantSettingsService;
import com.rafaga.backend.tenant.application.service.TenantSettingsService.TenantSettingsView;
import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/storefront/settings")
public class StorefrontSettingsController {
    private static final CacheControl SETTINGS_CACHE = CacheControl.maxAge(Duration.ofSeconds(60)).cachePublic();

    private final TenantSettingsService service;

    public StorefrontSettingsController(TenantSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<StorefrontSettingsResponse> get() {
        TenantSettingsView view = service.getCurrentSettings();
        return ResponseEntity.ok()
                .cacheControl(SETTINGS_CACHE)
                .body(new StorefrontSettingsResponse(
                        view.displayName(),
                        view.currency(),
                        view.timezone(),
                        view.contactEmail(),
                        view.contactPhone(),
                        view.whatsappNumber(),
                        view.address(),
                        view.primaryColor(),
                        view.accentColor(),
                        view.instagramUrl(),
                        view.facebookUrl(),
                        view.tiktokUrl()));
    }

    public record StorefrontSettingsResponse(
            String displayName,
            String currency,
            String timezone,
            String contactEmail,
            String contactPhone,
            String whatsappNumber,
            String address,
            String primaryColor,
            String accentColor,
            String instagramUrl,
            String facebookUrl,
            String tiktokUrl) {
    }
}
