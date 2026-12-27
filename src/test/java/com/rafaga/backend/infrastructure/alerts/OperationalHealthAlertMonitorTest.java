package com.rafaga.backend.infrastructure.alerts;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.common.application.JobOutcomeRegistry;
import com.rafaga.backend.infrastructure.web.admin.GatewayOperationsClient;
import com.rafaga.backend.tenant.application.PlatformDataSourceMetrics;
import com.rafaga.backend.tenant.application.TenantOperationsQuery;
import java.lang.management.MemoryUsage;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;

class OperationalHealthAlertMonitorTest {

    @Test
    void doesNothingWhenAlertsDisabled() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(false);
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);
        OperationalHealthAlertMonitor monitor = new OperationalHealthAlertMonitor(
                props, dispatcher, Map.of(), null, null, null, null, () -> null);

        monitor.evaluatePlatformHealth();

        verify(dispatcher, never()).notifyIncident(any(), any(), any(), any(), any());
        verify(dispatcher, never()).notifyRecovery(any(), any(), any());
    }

    @Test
    void alertsOnDegradedDependenciesResourcesJobsRoutingAndGateway() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(true);
        props.setRecipients(List.of("edwin@rafaga.app"));
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);

        HealthIndicator dbDown = () -> Health.down().build();
        HealthIndicator redisDegraded = () -> Health.status("DEGRADED").build();
        HealthIndicator keycloakUp = () -> Health.up().build();

        PlatformDataSourceMetrics dsMetrics = mock(PlatformDataSourceMetrics.class);
        when(dsMetrics.sharedPoolMetrics()).thenReturn(new PlatformDataSourceMetrics.PoolMetrics(9, 1, 10, 10, 2));

        JobOutcomeRegistry jobs = new JobOutcomeRegistry();
        try {
            jobs.execute("tenant.domain-activation", () -> { throw new IllegalStateException("cf down"); });
        } catch (IllegalStateException ignored) {
        }

        TenantOperationsQuery routing = mock(TenantOperationsQuery.class);
        when(routing.platformSummary()).thenReturn(new TenantOperationsQuery.PlatformRoutingSummary(
                2, 1, 1, 0, 0, Map.of("ACTIVE", 3L, "FAILED", 1L)));

        GatewayOperationsClient gateway = mock(GatewayOperationsClient.class);
        when(gateway.isConfigured()).thenReturn(true);
        when(gateway.fetchStatus()).thenReturn(new GatewayOperationsClient.GatewayStatusSummary(
                "DEGRADED", 12L, false, 300L, 3L, 0L));

        MemoryUsage highHeap = new MemoryUsage(0, 900L * 1024 * 1024, 950L * 1024 * 1024, 1000L * 1024 * 1024);

        OperationalHealthAlertMonitor monitor = new OperationalHealthAlertMonitor(
                props,
                dispatcher,
                Map.of(
                        "sharedDatabaseHealthIndicator", dbDown,
                        "redisHealthIndicator", redisDegraded,
                        "keycloakHealthIndicator", keycloakUp),
                dsMetrics,
                jobs,
                routing,
                gateway,
                () -> highHeap);

        monitor.evaluatePlatformHealth();

        verify(dispatcher).notifyIncident(eq("DEPENDENCY:sharedDatabase"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("DEPENDENCY:redis"),
                eq(OperationalAlertDispatcher.Severity.WARNING), any(), any(), any());
        verify(dispatcher).notifyRecovery(eq("DEPENDENCY:keycloak"), any(), any());
        verify(dispatcher).notifyIncident(eq("RESOURCE:shared-db-pool"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("RESOURCE:jvm-heap"),
                eq(OperationalAlertDispatcher.Severity.WARNING), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("JOB:tenant.domain-activation"),
                eq(OperationalAlertDispatcher.Severity.WARNING), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("ROUTING:targets"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("ROUTING:failed-domains"),
                eq(OperationalAlertDispatcher.Severity.WARNING), any(), any(), any());
        verify(dispatcher).notifyIncident(eq("GATEWAY:sync"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL), any(), any(), any());
    }

    @Test
    void notifiesRecoveryWhenHealthyAndIgnoresUnknownGateway() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(true);
        props.setRecipients(List.of("edwin@rafaga.app"));
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);

        PlatformDataSourceMetrics dsMetrics = mock(PlatformDataSourceMetrics.class);
        when(dsMetrics.sharedPoolMetrics()).thenReturn(new PlatformDataSourceMetrics.PoolMetrics(2, 8, 10, 10, 0));

        JobOutcomeRegistry jobs = new JobOutcomeRegistry();
        jobs.execute("tenant.domain-activation", () -> { });

        TenantOperationsQuery routing = mock(TenantOperationsQuery.class);
        when(routing.platformSummary()).thenReturn(new TenantOperationsQuery.PlatformRoutingSummary(
                1, 1, 0, 0, 0, Map.of("ACTIVE", 2L)));

        GatewayOperationsClient gateway = mock(GatewayOperationsClient.class);
        when(gateway.isConfigured()).thenReturn(false);
        when(gateway.fetchStatus()).thenReturn(GatewayOperationsClient.GatewayStatusSummary.unknown());

        MemoryUsage lowHeap = new MemoryUsage(0, 200L * 1024 * 1024, 300L * 1024 * 1024, 1000L * 1024 * 1024);

        OperationalHealthAlertMonitor monitor = new OperationalHealthAlertMonitor(
                props,
                dispatcher,
                Map.of("sharedDatabaseHealthIndicator", () -> Health.up().build()),
                dsMetrics,
                jobs,
                routing,
                gateway,
                () -> lowHeap);

        monitor.evaluatePlatformHealth();

        verify(dispatcher, never()).notifyIncident(any(), any(), any(), any(), any());
        verify(dispatcher).notifyRecovery(eq("DEPENDENCY:sharedDatabase"), any(), any());
        verify(dispatcher).notifyRecovery(eq("RESOURCE:shared-db-pool"), any(), any());
        verify(dispatcher).notifyRecovery(eq("RESOURCE:jvm-heap"), any(), any());
        verify(dispatcher).notifyRecovery(eq("JOB:tenant.domain-activation"), any(), any());
        verify(dispatcher).notifyRecovery(eq("ROUTING:targets"), any(), any());
        verify(dispatcher).notifyRecovery(eq("ROUTING:failed-domains"), any(), any());
        verify(dispatcher, never()).notifyRecovery(eq("GATEWAY:sync"), any(), any());
    }

    @Test
    void isolatesRoutingExceptionsAndAlertsWhenConfiguredGatewayIsUnreachable() {
        OperationalAlertProperties props = new OperationalAlertProperties();
        props.setEnabled(true);
        props.setRecipients(List.of("edwin@rafaga.app"));
        OperationalAlertDispatcher dispatcher = mock(OperationalAlertDispatcher.class);

        TenantOperationsQuery failingRouting = mock(TenantOperationsQuery.class);
        when(failingRouting.platformSummary()).thenThrow(new IllegalStateException("database down"));

        GatewayOperationsClient unreachableGateway = mock(GatewayOperationsClient.class);
        when(unreachableGateway.isConfigured()).thenReturn(true);
        when(unreachableGateway.fetchStatus()).thenReturn(GatewayOperationsClient.GatewayStatusSummary.unknown());

        OperationalHealthAlertMonitor monitor = new OperationalHealthAlertMonitor(
                props,
                dispatcher,
                Map.of(),
                null,
                null,
                failingRouting,
                unreachableGateway,
                () -> null);

        monitor.evaluatePlatformHealth();

        verify(dispatcher).notifyIncident(
                eq("GATEWAY:sync"),
                eq(OperationalAlertDispatcher.Severity.CRITICAL),
                any(),
                any(),
                any());
    }
}
