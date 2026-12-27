package com.rafaga.backend.infrastructure.alerts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class OperationalAlertDispatcherTest {

    @Test
    void skipsWhenDisabledOrNoRecipientsConfigured() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(false);
        props.setRecipients(List.of("edwin@rafaga.app"));
        OperationalAlertSender sender = mock(OperationalAlertSender.class);
        OperationalAlertDispatcher dispatcher = new OperationalAlertDispatcher(
                props, sender, Runnable::run, Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC));

        assertThat(dispatcher.notifyIncident("DEPENDENCY:redis", OperationalAlertDispatcher.Severity.CRITICAL,
                "Redis DOWN", "Redis unreachable", Map.of())).isFalse();
        assertThat(dispatcher.notifyRecovery("DEPENDENCY:redis", "Redis UP", "Recovered")).isFalse();
        verify(sender, never()).send(any());

        props.setEnabled(true);
        props.setRecipients(List.of("  ", ""));
        assertThat(dispatcher.notifyIncident("DEPENDENCY:redis", OperationalAlertDispatcher.Severity.CRITICAL,
                "Redis DOWN", "Redis unreachable", Map.of())).isFalse();
        verify(sender, never()).send(any());
    }

    @Test
    void enforcesCooldownAndSendsRecoveryWhenIncidentResolves() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-27T10:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
        OperationalAlertProperties props = enabledProperties();
        OperationalAlertSender sender = mock(OperationalAlertSender.class);
        OperationalAlertDispatcher dispatcher = new OperationalAlertDispatcher(
                props, sender, Runnable::run, mutableClock);

        // First incident sends
        assertThat(dispatcher.notifyIncident("DEPENDENCY:redis", OperationalAlertDispatcher.Severity.CRITICAL,
                "Redis DOWN", "Redis unreachable", Map.of("component", "redis", "status", "DOWN"))).isTrue();
        // Repeated within cooldown is suppressed
        now.set(now.get().plusSeconds(60));
        assertThat(dispatcher.notifyIncident("DEPENDENCY:redis", OperationalAlertDispatcher.Severity.CRITICAL,
                "Redis DOWN", "Still unreachable", Map.of())).isFalse();
        // After cooldown elapses, sends again
        now.set(now.get().plus(Duration.ofMinutes(15)));
        assertThat(dispatcher.notifyIncident("DEPENDENCY:redis", OperationalAlertDispatcher.Severity.CRITICAL,
                "Redis DOWN", "Still unreachable", Map.of())).isTrue();

        // Recovery sends once and clears active state
        assertThat(dispatcher.notifyRecovery("DEPENDENCY:redis", "Redis recovered", "Back UP")).isTrue();
        assertThat(dispatcher.notifyRecovery("DEPENDENCY:redis", "Redis recovered", "Back UP")).isFalse();

        ArgumentCaptor<OperationalAlertSender.AlertEmail> captor =
                ArgumentCaptor.forClass(OperationalAlertSender.AlertEmail.class);
        verify(sender, times(3)).send(captor.capture());
        List<OperationalAlertSender.AlertEmail> sent = captor.getAllValues();
        assertThat(sent.get(0).subject()).isEqualTo("[production][CRITICAL] Redis DOWN");
        assertThat(sent.get(0).recipients()).containsExactly("edwin@rafaga.app");
        assertThat(sent.get(0).htmlBody()).contains("redis").contains("DOWN");
        assertThat(sent.get(2).subject()).isEqualTo("[production][RESOLVED] Redis recovered");
    }

    @Test
    void swallowsSenderExceptionsWithoutPropagating() {
        OperationalAlertProperties props = enabledProperties();
        OperationalAlertSender sender = mock(OperationalAlertSender.class);
        doThrow(new RuntimeException("boom")).when(sender).send(any());
        OperationalAlertDispatcher dispatcher = new OperationalAlertDispatcher(
                props, sender, Runnable::run, Clock.fixed(Instant.parse("2026-12-27T10:00:00Z"), ZoneOffset.UTC));

        assertThat(dispatcher.notifyIncident("HTTP_5XX:/api/orders", OperationalAlertDispatcher.Severity.CRITICAL,
                "HTTP 500", "Failure", Map.of("path", "/api/orders"))).isTrue();
        verify(sender, times(1)).send(any());
    }

    private static OperationalAlertProperties enabledProperties() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(true);
        props.setRecipients(List.of("edwin@rafaga.app"));
        props.setEnvironment("production");
        props.setCooldown(Duration.ofMinutes(15));
        return props;
    }
}
