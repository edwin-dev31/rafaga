package com.rafaga.backend.infrastructure.alerts;

import com.rafaga.backend.common.application.LogSanitizer;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * Deduplicates, rate-limits (cooldown), and dispatches operational alert emails asynchronously
 * on a bounded single-threaded executor so error storms never block request threads or grow memory.
 */
@Service
public class OperationalAlertDispatcher {
    private static final Logger log = LoggerFactory.getLogger(OperationalAlertDispatcher.class);
    private static final int MAX_PENDING_ALERTS = 32;
    static final int MAX_TRACKED_KEYS = 256;

    private final OperationalAlertProperties properties;
    private final OperationalAlertSender sender;
    private final Executor executor;
    private final ExecutorService ownedExecutor;
    private final Clock clock;
    private final ConcurrentMap<String, Instant> lastSentByKey = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Boolean> activeIncidents = new ConcurrentHashMap<>();

    @Autowired
    public OperationalAlertDispatcher(
            OperationalAlertProperties properties,
            OperationalAlertSender sender) {
        this(properties, sender, createBoundedExecutor(), Clock.systemUTC(), true);
    }

    OperationalAlertDispatcher(
            OperationalAlertProperties properties,
            OperationalAlertSender sender,
            Executor executor,
            Clock clock) {
        this(properties, sender, executor, clock, false);
    }

    private OperationalAlertDispatcher(
            OperationalAlertProperties properties,
            OperationalAlertSender sender,
            Executor executor,
            Clock clock,
            boolean ownsExecutor) {
        this.properties = Objects.requireNonNull(properties, "properties must not be null");
        this.sender = Objects.requireNonNull(sender, "sender must not be null");
        this.executor = Objects.requireNonNull(executor, "executor must not be null");
        this.ownedExecutor = ownsExecutor && executor instanceof ExecutorService service ? service : null;
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public boolean notifyIncident(
            String alertKey,
            Severity severity,
            String title,
            String summary,
            Map<String, String> details) {
        return dispatchIncident(alertKey, severity, title, summary, details, true);
    }

    public boolean notifyOneShotIncident(
            String alertKey,
            Severity severity,
            String title,
            String summary,
            Map<String, String> details) {
        return dispatchIncident(alertKey, severity, title, summary, details, false);
    }

    private boolean dispatchIncident(
            String alertKey,
            Severity severity,
            String title,
            String summary,
            Map<String, String> details,
            boolean trackRecovery) {
        if (!isDeliverable() || alertKey == null || alertKey.isBlank()) {
            return false;
        }
        Instant now = Instant.now(clock);
        Duration cooldown = effectiveCooldown();
        evictExpiredAndCap(now, cooldown);
        CooldownSlot slot = tryAcquireCooldownSlot(alertKey, now, cooldown);
        if (!slot.acquired()) {
            return false;
        }
        String env = safeText(properties.getEnvironment(), "default");
        String subject = "[" + env + "][" + severity.name() + "] " + safeText(title, alertKey);
        Map<String, String> safeDetails = sanitizeDetails(details);
        String html = renderHtml(env, severity.name(), "#b91c1c", title, summary, now, safeDetails);
        String text = renderText(env, severity.name(), title, summary, now, safeDetails);
        if (!dispatchAsync(subject, html, text)) {
            restoreCooldownSlot(alertKey, now, slot.previousSent());
            return false;
        }
        if (trackRecovery && activeIncidents.size() < MAX_TRACKED_KEYS) {
            activeIncidents.put(alertKey, Boolean.TRUE);
        }
        return true;
    }

    public boolean notifyRecovery(String alertKey, String title, String summary) {
        if (!isDeliverable() || alertKey == null || alertKey.isBlank()) {
            return false;
        }
        if (activeIncidents.remove(alertKey) == null) {
            return false;
        }
        Instant now = Instant.now(clock);
        String env = safeText(properties.getEnvironment(), "default");
        String subject = "[" + env + "][RESOLVED] " + safeText(title, alertKey);
        String html = renderHtml(env, "RESOLVED", "#15803d", title, summary, now, Map.of());
        String text = renderText(env, "RESOLVED", title, summary, now, Map.of());
        if (!dispatchAsync(subject, html, text)) {
            activeIncidents.put(alertKey, Boolean.TRUE);
            return false;
        }
        lastSentByKey.remove(alertKey);
        return true;
    }

    @PreDestroy
    void shutdown() {
        if (ownedExecutor != null) {
            ownedExecutor.shutdown();
        }
    }

    private boolean isDeliverable() {
        return properties.isEnabled() && !properties.getRecipients().isEmpty();
    }

    private Duration effectiveCooldown() {
        return properties.getCooldown() == null ? Duration.ofMinutes(15) : properties.getCooldown();
    }

    private record CooldownSlot(boolean acquired, Instant previousSent) {
    }

    private CooldownSlot tryAcquireCooldownSlot(String alertKey, Instant now, Duration cooldown) {
        CooldownSlot[] result = {new CooldownSlot(false, null)};
        lastSentByKey.compute(alertKey, (key, previous) -> {
            if (previous == null || !now.isBefore(previous.plus(cooldown))) {
                result[0] = new CooldownSlot(true, previous);
                return now;
            }
            return previous;
        });
        return result[0];
    }

    private void restoreCooldownSlot(String alertKey, Instant attemptedAt, Instant previousSent) {
        if (previousSent == null) {
            lastSentByKey.remove(alertKey, attemptedAt);
        } else {
            lastSentByKey.replace(alertKey, attemptedAt, previousSent);
        }
    }

    private void evictExpiredAndCap(Instant now, Duration cooldown) {
        lastSentByKey.entrySet().removeIf(entry -> !now.isBefore(entry.getValue().plus(cooldown)));
        if (lastSentByKey.size() >= MAX_TRACKED_KEYS) {
            lastSentByKey.entrySet().stream()
                    .min(Map.Entry.comparingByValue())
                    .ifPresent(oldest -> lastSentByKey.remove(oldest.getKey(), oldest.getValue()));
        }
    }

    private boolean dispatchAsync(String subject, String html, String text) {
        OperationalAlertSender.AlertEmail email = new OperationalAlertSender.AlertEmail(
                properties.getFrom(),
                properties.getRecipients(),
                subject,
                html,
                text,
                "ops-alert-" + UUID.randomUUID());
        try {
            executor.execute(() -> {
                try {
                    sender.send(email);
                } catch (RuntimeException ex) {
                    log.warn("event=ops.alert.dispatch outcome=FAILED reason={}", ex.getClass().getSimpleName());
                }
            });
            return true;
        } catch (RejectedExecutionException ex) {
            log.warn("event=ops.alert.dispatch outcome=DROPPED reason=queue_full");
            return false;
        }
    }

    private static ExecutorService createBoundedExecutor() {
        return new ThreadPoolExecutor(
                1,
                1,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(MAX_PENDING_ALERTS),
                runnable -> {
                    Thread thread = new Thread(runnable, "rafaga-alert-sender");
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }

    private static Map<String, String> sanitizeDetails(Map<String, String> details) {
        if (details == null || details.isEmpty()) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        details.forEach((key, value) -> {
            if (key != null && !key.isBlank() && value != null && !value.isBlank()) {
                result.put(LogSanitizer.sanitize(key), LogSanitizer.sanitize(value));
            }
        });
        return result;
    }

    private static String renderHtml(
            String env,
            String badge,
            String badgeColor,
            String title,
            String summary,
            Instant timestamp,
            Map<String, String> details) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<div style=\"font-family:Arial,sans-serif;max-width:640px;color:#111827;\">")
                .append("<p style=\"margin:0 0 12px;\"><span style=\"display:inline-block;padding:4px 10px;")
                .append("border-radius:4px;color:#ffffff;font-weight:bold;background:")
                .append(badgeColor).append(";\">").append(escapeHtml(badge)).append("</span> ")
                .append("<span style=\"color:#6b7280;font-size:13px;\">env: ").append(escapeHtml(env))
                .append(" · ").append(escapeHtml(timestamp.toString())).append("</span></p>")
                .append("<h2 style=\"margin:0 0 8px;font-size:18px;\">").append(escapeHtml(safeText(title, "")))
                .append("</h2>")
                .append("<p style=\"margin:0 0 16px;font-size:14px;line-height:1.5;\">")
                .append(escapeHtml(safeText(summary, ""))).append("</p>");
        if (!details.isEmpty()) {
            sb.append("<table style=\"border-collapse:collapse;width:100%;font-size:13px;\">");
            details.forEach((key, value) -> sb.append("<tr><td style=\"padding:6px 10px;border:1px solid #e5e7eb;")
                    .append("font-weight:bold;background:#f9fafb;width:35%;\">")
                    .append(escapeHtml(key))
                    .append("</td><td style=\"padding:6px 10px;border:1px solid #e5e7eb;\">")
                    .append(escapeHtml(value))
                    .append("</td></tr>"));
            sb.append("</table>");
        }
        sb.append("</div>");
        return sb.toString();
    }

    private static String renderText(
            String env,
            String badge,
            String title,
            String summary,
            Instant timestamp,
            Map<String, String> details) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("[").append(env).append("][").append(badge).append("] ")
                .append(safeText(title, "")).append('\n')
                .append("Time: ").append(timestamp).append("\n\n")
                .append(safeText(summary, "")).append('\n');
        if (!details.isEmpty()) {
            sb.append('\n');
            details.forEach((key, value) -> sb.append("- ").append(key).append(": ").append(value).append('\n'));
        }
        return sb.toString();
    }

    private static String safeText(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : LogSanitizer.sanitize(value);
    }

    private static String escapeHtml(String value) {
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");
    }

    public enum Severity {
        WARNING,
        CRITICAL
    }
}
