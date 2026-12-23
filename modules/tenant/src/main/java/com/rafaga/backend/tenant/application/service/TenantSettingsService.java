package com.rafaga.backend.tenant.application.service;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantSettingsJpaRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Currency;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class TenantSettingsService {
    static final String SETTINGS_CACHE_KEY =
            "T(com.rafaga.backend.common.application.tenant.TenantContext).getCurrentTenantId()";
    private static final Pattern HEX_COLOR = Pattern.compile("^#[0-9A-Fa-f]{6}$");
    private static final Pattern HTTP_URL = Pattern.compile("^https?://[^\\s]+$", Pattern.CASE_INSENSITIVE);

    private final TenantSettingsJpaRepository repository;
    private final TenantRegistry tenantRegistry;
    private final Clock clock;

    @Autowired
    public TenantSettingsService(TenantSettingsJpaRepository repository, TenantRegistry tenantRegistry) {
        this(repository, tenantRegistry, Clock.systemUTC());
    }

    TenantSettingsService(TenantSettingsJpaRepository repository, TenantRegistry tenantRegistry, Clock clock) {
        this.repository = repository;
        this.tenantRegistry = tenantRegistry;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    @Cacheable(cacheNames = "tenant-settings", key = SETTINGS_CACHE_KEY, sync = true)
    public TenantSettingsView getCurrentSettings() {
        String tenantId = TenantContext.getCurrentTenantId();
        String fallbackName = tenantRegistry.findById(tenantId).map(TenantConfig::name).orElse(tenantId);
        return repository.findById(tenantId)
                .map(entity -> toView(entity, fallbackName))
                .orElseGet(() -> new TenantSettingsView(
                        tenantId,
                        fallbackName,
                        "COP",
                        "America/Bogota",
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null,
                        null));
    }

    @Transactional
    @CacheEvict(cacheNames = "tenant-settings", key = SETTINGS_CACHE_KEY)
    public TenantSettingsView updateCurrentSettings(UpdateCommand command) {
        String tenantId = TenantContext.getCurrentTenantId();
        String fallbackName = tenantRegistry.findById(tenantId).map(TenantConfig::name).orElse(tenantId);

        String currency = validateCurrency(command.currency());
        String timezone = validateTimezone(command.timezone());
        String primaryColor = validateOptionalHexColor(command.primaryColor(), "primaryColor");
        String accentColor = validateOptionalHexColor(command.accentColor(), "accentColor");
        String instagramUrl = validateOptionalUrl(command.instagramUrl(), "instagramUrl");
        String facebookUrl = validateOptionalUrl(command.facebookUrl(), "facebookUrl");
        String tiktokUrl = validateOptionalUrl(command.tiktokUrl(), "tiktokUrl");

        Instant now = clock.instant();
        TenantSettingsEntity entity = repository.findById(tenantId)
                .orElseGet(() -> new TenantSettingsEntity(tenantId, fallbackName, now));

        entity.setDisplayName(normalizeOptional(command.displayName()));
        entity.setCurrency(currency);
        entity.setTimezone(timezone);
        entity.setContactEmail(normalizeOptional(command.contactEmail()));
        entity.setContactPhone(normalizeOptional(command.contactPhone()));
        entity.setWhatsappNumber(normalizeOptional(command.whatsappNumber()));
        entity.setAddress(normalizeOptional(command.address()));
        entity.setPrimaryColor(primaryColor);
        entity.setAccentColor(accentColor);
        entity.setInstagramUrl(instagramUrl);
        entity.setFacebookUrl(facebookUrl);
        entity.setTiktokUrl(tiktokUrl);
        entity.setUpdatedAt(now);

        return toView(repository.saveAndFlush(entity), fallbackName);
    }

    private static TenantSettingsView toView(TenantSettingsEntity entity, String fallbackName) {
        String displayName = (entity.getDisplayName() == null || entity.getDisplayName().isBlank())
                ? fallbackName
                : entity.getDisplayName();
        return new TenantSettingsView(
                entity.getTenantId(),
                displayName,
                entity.getCurrency(),
                entity.getTimezone(),
                entity.getContactEmail(),
                entity.getContactPhone(),
                entity.getWhatsappNumber(),
                entity.getAddress(),
                entity.getPrimaryColor(),
                entity.getAccentColor(),
                entity.getInstagramUrl(),
                entity.getFacebookUrl(),
                entity.getTiktokUrl(),
                entity.getUpdatedAt());
    }

    private static String validateCurrency(String raw) {
        if (raw == null || raw.isBlank()) {
            return "COP";
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        try {
            Currency.getInstance(normalized);
            return normalized;
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Invalid ISO-4217 currency code: " + raw);
        }
    }

    private static String validateTimezone(String raw) {
        if (raw == null || raw.isBlank()) {
            return "America/Bogota";
        }
        String normalized = raw.trim();
        try {
            ZoneId.of(normalized);
            return normalized;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Invalid IANA timezone: " + raw);
        }
    }

    private static String validateOptionalHexColor(String raw, String field) {
        String normalized = normalizeOptional(raw);
        if (normalized == null) {
            return null;
        }
        if (!HEX_COLOR.matcher(normalized).matches()) {
            throw new IllegalArgumentException(field + " must be a valid hex color (#RRGGBB)");
        }
        return normalized.toUpperCase(Locale.ROOT);
    }

    private static String validateOptionalUrl(String raw, String field) {
        String normalized = normalizeOptional(raw);
        if (normalized == null) {
            return null;
        }
        if (!HTTP_URL.matcher(normalized).matches()) {
            throw new IllegalArgumentException(field + " must be a valid http(s) URL");
        }
        return normalized;
    }

    private static String normalizeOptional(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    public record UpdateCommand(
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
        public UpdateCommand(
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

    public record TenantSettingsView(
            String tenantId,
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
            String tiktokUrl,
            Instant updatedAt) {
        public TenantSettingsView(
                String tenantId,
                String displayName,
                String currency,
                String timezone,
                String contactEmail,
                String contactPhone,
                String whatsappNumber,
                String address,
                String primaryColor,
                String accentColor,
                Instant updatedAt) {
            this(tenantId, displayName, currency, timezone, contactEmail, contactPhone,
                    whatsappNumber, address, primaryColor, accentColor, null, null, null, updatedAt);
        }
    }
}
