package com.rafaga.backend.infrastructure.alerts;

import com.rafaga.backend.common.application.JobOutcomeRegistry;
import com.rafaga.backend.infrastructure.web.admin.GatewayOperationsClient;
import com.rafaga.backend.tenant.application.PlatformDataSourceMetrics;
import com.rafaga.backend.tenant.application.TenantOperationsQuery;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Low-overhead periodic health and operational metrics check that notifies configured
 * recipients via email on degradation and sends a recovery notice once healthy again.
 */
@Component
public class OperationalHealthAlertMonitor {
    private static final Logger log = LoggerFactory.getLogger(OperationalHealthAlertMonitor.class);
    private static final Map<String, String> WATCHED_DEPENDENCIES = Map.of(
            "sharedDatabase", "sharedDatabaseHealthIndicator",
            "dedicatedDatabases", "dedicatedDatabaseHealthIndicator",
            "redis", "redisHealthIndicator",
            "keycloak", "keycloakHealthIndicator");

    private final OperationalAlertProperties properties;
    private final OperationalAlertDispatcher dispatcher;
    private final Map<String, HealthIndicator> healthIndicators;
    private final PlatformDataSourceMetrics dataSourceMetrics;
    private final JobOutcomeRegistry jobOutcomes;
    private final TenantOperationsQuery tenantOperationsQuery;
    private final GatewayOperationsClient gatewayOperationsClient;
    private final Supplier<MemoryUsage> heapUsageSupplier;

    @Autowired
    public OperationalHealthAlertMonitor(
            OperationalAlertProperties properties,
            OperationalAlertDispatcher dispatcher,
            Map<String, HealthIndicator> healthIndicators,
            PlatformDataSourceMetrics dataSourceMetrics,
            JobOutcomeRegistry jobOutcomes,
            TenantOperationsQuery tenantOperationsQuery,
            GatewayOperationsClient gatewayOperationsClient) {
        this(properties, dispatcher, healthIndicators, dataSourceMetrics, jobOutcomes,
                tenantOperationsQuery, gatewayOperationsClient,
                () -> ManagementFactory.getMemoryMXBean().getHeapMemoryUsage());
    }

    OperationalHealthAlertMonitor(
            OperationalAlertProperties properties,
            OperationalAlertDispatcher dispatcher,
            Map<String, HealthIndicator> healthIndicators,
            PlatformDataSourceMetrics dataSourceMetrics,
            JobOutcomeRegistry jobOutcomes,
            TenantOperationsQuery tenantOperationsQuery,
            GatewayOperationsClient gatewayOperationsClient,
            Supplier<MemoryUsage> heapUsageSupplier) {
        this.properties = properties;
        this.dispatcher = dispatcher;
        this.healthIndicators = Map.copyOf(healthIndicators);
        this.dataSourceMetrics = dataSourceMetrics;
        this.jobOutcomes = jobOutcomes;
        this.tenantOperationsQuery = tenantOperationsQuery;
        this.gatewayOperationsClient = gatewayOperationsClient;
        this.heapUsageSupplier = heapUsageSupplier;
    }

    @Scheduled(fixedDelayString = "${rafaga.alerts.check-interval:5m}")
    @SchedulerLock(name = "ops.health-alert-monitor", lockAtMostFor = "PT4M")
    public void evaluatePlatformHealth() {
        if (!properties.isEnabled()) {
            return;
        }
        runSafely("dependencies", this::checkDependencies);
        runSafely("shared-db-pool", this::checkSharedDatabasePool);
        runSafely("jvm-heap", this::checkJvmHeap);
        runSafely("jobs", this::checkJobs);
        runSafely("routing-and-domains", this::checkRoutingAndDomains);
        runSafely("gateway", this::checkGateway);
    }

    private void runSafely(String checkName, Runnable check) {
        try {
            check.run();
        } catch (RuntimeException ex) {
            log.warn("event=ops.health.monitor.check outcome=FAILED check={} reason={}",
                    checkName, ex.getClass().getSimpleName());
        }
    }

    private void checkDependencies() {
        WATCHED_DEPENDENCIES.forEach((componentName, indicatorBean) -> {
            HealthIndicator indicator = healthIndicators.get(indicatorBean);
            if (indicator == null) {
                return;
            }
            String status = indicator.health().getStatus().getCode();
            String alertKey = "DEPENDENCY:" + componentName;
            if ("DOWN".equals(status) || "OUT_OF_SERVICE".equals(status)) {
                dispatcher.notifyIncident(
                        alertKey,
                        OperationalAlertDispatcher.Severity.CRITICAL,
                        "Dependency " + componentName + " is " + status,
                        "Health indicator reported " + componentName + " as " + status + ".",
                        Map.of("component", componentName, "status", status));
            } else if ("DEGRADED".equals(status)) {
                dispatcher.notifyIncident(
                        alertKey,
                        OperationalAlertDispatcher.Severity.WARNING,
                        "Dependency " + componentName + " is DEGRADED",
                        "Health indicator reported " + componentName + " as DEGRADED.",
                        Map.of("component", componentName, "status", status));
            } else if ("UP".equals(status)) {
                dispatcher.notifyRecovery(
                        alertKey,
                        "Dependency " + componentName + " recovered",
                        "Health indicator for " + componentName + " is back to UP.");
            }
        });
    }

    private void checkSharedDatabasePool() {
        if (dataSourceMetrics == null) {
            return;
        }
        PlatformDataSourceMetrics.PoolMetrics pool = dataSourceMetrics.sharedPoolMetrics();
        int usagePercent = pool.maximum() > 0 ? (int) ((pool.active() * 100L) / pool.maximum()) : 0;
        String alertKey = "RESOURCE:shared-db-pool";
        if (pool.pending() > 0 || usagePercent >= properties.getDbPoolUsageThresholdPercent()) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("active", String.valueOf(pool.active()));
            details.put("idle", String.valueOf(pool.idle()));
            details.put("maximum", String.valueOf(pool.maximum()));
            details.put("pending", String.valueOf(pool.pending()));
            details.put("usagePercent", usagePercent + "%");
            dispatcher.notifyIncident(
                    alertKey,
                    pool.pending() > 0
                            ? OperationalAlertDispatcher.Severity.CRITICAL
                            : OperationalAlertDispatcher.Severity.WARNING,
                    "Shared database connection pool pressure",
                    "Shared HikariCP pool exceeded threshold or has threads waiting for connections.",
                    details);
        } else {
            dispatcher.notifyRecovery(
                    alertKey,
                    "Shared database connection pool normalized",
                    "Shared HikariCP pool usage returned below threshold (" + usagePercent + "%).");
        }
    }

    private void checkJvmHeap() {
        MemoryUsage heap = heapUsageSupplier.get();
        if (heap == null || heap.getMax() <= 0) {
            return;
        }
        int usagePercent = (int) ((heap.getUsed() * 100L) / heap.getMax());
        String alertKey = "RESOURCE:jvm-heap";
        if (usagePercent >= properties.getHeapUsageThresholdPercent()) {
            dispatcher.notifyIncident(
                    alertKey,
                    OperationalAlertDispatcher.Severity.WARNING,
                    "High JVM heap memory usage (" + usagePercent + "%)",
                    "JVM heap usage exceeded the configured threshold of "
                            + properties.getHeapUsageThresholdPercent() + "%.",
                    Map.of(
                            "usedMB", String.valueOf(heap.getUsed() / (1024 * 1024)),
                            "maxMB", String.valueOf(heap.getMax() / (1024 * 1024)),
                            "usagePercent", usagePercent + "%"));
        } else {
            dispatcher.notifyRecovery(
                    alertKey,
                    "JVM heap memory usage normalized",
                    "JVM heap usage returned below threshold (" + usagePercent + "%).");
        }
    }

    private void checkJobs() {
        if (jobOutcomes == null) {
            return;
        }
        List<JobOutcomeRegistry.Outcome> outcomes = jobOutcomes.snapshot();
        for (JobOutcomeRegistry.Outcome outcome : outcomes) {
            String alertKey = "JOB:" + outcome.job();
            if (outcome.status() == JobOutcomeRegistry.Status.FAILURE) {
                dispatcher.notifyIncident(
                        alertKey,
                        OperationalAlertDispatcher.Severity.WARNING,
                        "Scheduled job failed: " + outcome.job(),
                        "Latest execution of scheduled job " + outcome.job() + " ended with FAILURE.",
                        Map.of(
                                "job", outcome.job(),
                                "completedAt", String.valueOf(outcome.completedAt())));
            } else {
                dispatcher.notifyRecovery(
                        alertKey,
                        "Scheduled job recovered: " + outcome.job(),
                        "Scheduled job " + outcome.job() + " completed with SUCCESS.");
            }
        }
    }

    private void checkRoutingAndDomains() {
        if (tenantOperationsQuery == null) {
            return;
        }
        TenantOperationsQuery.PlatformRoutingSummary routing = tenantOperationsQuery.platformSummary();
        String targetsKey = "ROUTING:targets";
        if (routing.unhealthyTargets() > 0 || routing.saturatedTargets() > 0) {
            dispatcher.notifyIncident(
                    targetsKey,
                    routing.unhealthyTargets() > 0
                            ? OperationalAlertDispatcher.Severity.CRITICAL
                            : OperationalAlertDispatcher.Severity.WARNING,
                    "Deployment target health/capacity degradation",
                    "One or more deployment targets are unhealthy or saturated.",
                    Map.of(
                            "totalTargets", String.valueOf(routing.totalTargets()),
                            "healthyTargets", String.valueOf(routing.healthyTargets()),
                            "unhealthyTargets", String.valueOf(routing.unhealthyTargets()),
                            "saturatedTargets", String.valueOf(routing.saturatedTargets())));
        } else {
            dispatcher.notifyRecovery(
                    targetsKey,
                    "Deployment targets healthy",
                    "All deployment targets are healthy and within capacity.");
        }

        long failedDomains = routing.domainCountsByStatus().getOrDefault("FAILED", 0L);
        String domainsKey = "ROUTING:failed-domains";
        if (failedDomains > 0) {
            dispatcher.notifyIncident(
                    domainsKey,
                    OperationalAlertDispatcher.Severity.WARNING,
                    "Custom domains in FAILED state (" + failedDomains + ")",
                    "One or more tenant custom domains failed Cloudflare/DNS activation.",
                    Map.of("failedDomains", String.valueOf(failedDomains)));
        } else {
            dispatcher.notifyRecovery(
                    domainsKey,
                    "No custom domains in FAILED state",
                    "All failed custom domains have been resolved or removed.");
        }
    }

    private void checkGateway() {
        if (gatewayOperationsClient == null || !gatewayOperationsClient.isConfigured()) {
            return;
        }
        GatewayOperationsClient.GatewayStatusSummary gateway = gatewayOperationsClient.fetchStatus();
        String alertKey = "GATEWAY:sync";
        boolean stale = gateway.configAgeSeconds() != null
                && gateway.configAgeSeconds() > properties.getGatewayMaxConfigAgeSeconds();
        if (!"UP".equals(gateway.status()) || !gateway.configValid() || stale) {
            Map<String, String> details = new LinkedHashMap<>();
            details.put("status", String.valueOf(gateway.status()));
            details.put("configValid", String.valueOf(gateway.configValid()));
            details.put("configAgeSeconds", String.valueOf(gateway.configAgeSeconds()));
            details.put("directoryVersion", String.valueOf(gateway.directoryVersion()));
            details.put("activeHostsCount", String.valueOf(gateway.activeHostsCount()));
            dispatcher.notifyIncident(
                    alertKey,
                    OperationalAlertDispatcher.Severity.CRITICAL,
                    "Gateway directory sync degraded",
                    "Traefik gateway reported invalid or stale tenant directory configuration.",
                    details);
        } else {
            dispatcher.notifyRecovery(
                    alertKey,
                    "Gateway directory sync healthy",
                    "Traefik gateway configuration is valid and up to date (v" + gateway.directoryVersion() + ").");
        }
    }
}
