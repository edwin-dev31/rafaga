package com.rafaga.backend.tenant.application.service.routing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.port.DeploymentTargetHealthProbe;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetCapacity;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetStatus;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class DeploymentTargetServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-07T12:00:00Z");

    @Test
    void registersValidatesVerifiesAndUpdatesDeploymentTargets() {
        DeploymentTargetRepository repo = mock(DeploymentTargetRepository.class);
        DeploymentTargetHealthProbe probe = mock(DeploymentTargetHealthProbe.class);
        when(repo.save(any())).thenAnswer(inv -> inv.getArgument(0));
        DeploymentTargetService service = new DeploymentTargetService(repo, probe, Clock.fixed(NOW, ZoneOffset.UTC));

        var created = service.registerTarget(
                "vip-node-1", DeploymentTargetType.DEDICATED_INSTANCE, "HTTPS", "https://vip.internal:8443", null);
        assertThat(created.id()).isEqualTo("vip-node-1");
        assertThat(created.protocol()).isEqualTo("https");
        assertThat(created.healthPath()).isEqualTo("/actuator/health/readiness");

        DeploymentTargetEntity entity = new DeploymentTargetEntity(
                "vip-node-1", DeploymentTargetType.DEDICATED_INSTANCE, "https",
                "https://vip.internal:8443", "/healthz", NOW);
        when(repo.findById("vip-node-1")).thenReturn(Optional.of(entity));
        when(repo.findAll()).thenReturn(List.of(entity));
        when(probe.isHealthy("https", "https://vip.internal:8443", "/healthz")).thenReturn(true, false);

        assertThat(service.verifyHealth("vip-node-1").status()).isEqualTo(DeploymentTargetStatus.HEALTHY);
        assertThat(service.verifyHealth("vip-node-1").status()).isEqualTo(DeploymentTargetStatus.UNHEALTHY);

        var updated = service.updateState("vip-node-1", DeploymentTargetStatus.DRAINING, DeploymentTargetCapacity.FULL);
        assertThat(updated.status()).isEqualTo(DeploymentTargetStatus.DRAINING);
        assertThat(updated.capacity()).isEqualTo(DeploymentTargetCapacity.FULL);

        var unchanged = service.updateState("vip-node-1", null, null);
        assertThat(unchanged.status()).isEqualTo(DeploymentTargetStatus.DRAINING);

        assertThat(service.listTargets()).hasSize(1);
        assertThat(service.getTarget("vip-node-1").id()).isEqualTo("vip-node-1");
    }

    @Test
    void rejectsInvalidTargetRegistrationsAndUnknownLookups() {
        DeploymentTargetRepository repo = mock(DeploymentTargetRepository.class);
        DeploymentTargetHealthProbe probe = mock(DeploymentTargetHealthProbe.class);
        when(repo.existsById("existing-1")).thenReturn(true);
        DeploymentTargetService service = new DeploymentTargetService(repo, probe);

        assertThatThrownBy(() -> service.registerTarget(null, DeploymentTargetType.SHARED_POOL, "http", "http://a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("bad id!", DeploymentTargetType.SHARED_POOL, "http", "http://a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("existing-1", DeploymentTargetType.SHARED_POOL, "http", "http://a", "/h"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "ftp", "ftp://a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", null, "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "http://*.a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "not a uri", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "https", "http://a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "http://u:p@a", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "http://a?x=1", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "http://a#f", "/h"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.registerTarget("t1", DeploymentTargetType.SHARED_POOL, "http", "http://a", "no-slash"))
                .isInstanceOf(IllegalArgumentException.class);

        assertThatThrownBy(() -> service.verifyHealth("missing")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.updateState("missing", DeploymentTargetStatus.HEALTHY, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.getTarget("missing")).isInstanceOf(IllegalArgumentException.class);
    }
}
