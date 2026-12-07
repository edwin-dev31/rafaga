package com.rafaga.backend.common.application;

/** Neutralizes CR/LF characters before writing user- or request-derived values to structured logs. */
public final class LogSanitizer {
    private LogSanitizer() {
    }

    public static String sanitize(String value) {
        return value == null ? "null" : value.replace('\r', '_').replace('\n', '_');
    }
}
