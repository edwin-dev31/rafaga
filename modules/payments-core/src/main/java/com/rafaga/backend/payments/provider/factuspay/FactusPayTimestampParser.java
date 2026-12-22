package com.rafaga.backend.payments.provider.factuspay;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Locale;

/**
 * Parses timestamps returned by FactusPay API and webhooks.
 * FactusPay returns either ISO-8601 UTC strings (e.g. {@code 2026-09-04T15:20:00.000000Z})
 * or Colombia local timestamps formatted as {@code dd-MM-yyyy hh:mm:ss a}.
 */
final class FactusPayTimestampParser {

    private static final ZoneId COLOMBIA_ZONE = ZoneId.of("America/Bogota");
    private static final DateTimeFormatter LOCAL_12H =
            DateTimeFormatter.ofPattern("dd-MM-yyyy hh:mm:ss a", Locale.ENGLISH);

    private FactusPayTimestampParser() {
    }

    static Instant parseOptional(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        try {
            return Instant.parse(trimmed);
        } catch (DateTimeParseException ignored) {
            // Try offset or local format below.
        }
        try {
            return OffsetDateTime.parse(trimmed).toInstant();
        } catch (DateTimeParseException ignored) {
            // Try Colombia 12h format below.
        }
        try {
            LocalDateTime local = LocalDateTime.parse(trimmed.toUpperCase(Locale.ENGLISH), LOCAL_12H);
            return local.atZone(COLOMBIA_ZONE).toInstant();
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }
}
