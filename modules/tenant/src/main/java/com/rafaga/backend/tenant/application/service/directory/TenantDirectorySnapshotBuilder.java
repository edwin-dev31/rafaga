package com.rafaga.backend.tenant.application.service.directory;

import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.domain.model.TenantDirectoryEntry;
import com.rafaga.backend.tenant.domain.model.TenantDirectorySnapshot;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetEntity;
import com.rafaga.backend.tenant.infrastructure.persistence.DeploymentTargetRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryState;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDirectoryStateRepository;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControl;
import com.rafaga.backend.tenant.infrastructure.persistence.TenantDomainControlRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class TenantDirectorySnapshotBuilder {
    private final TenantDomainControlRepository domains;
    private final TenantDirectoryStateRepository state;
    private final DeploymentTargetRepository targets;

    public TenantDirectorySnapshotBuilder(
            TenantDomainControlRepository domains,
            TenantDirectoryStateRepository state,
            DeploymentTargetRepository targets) {
        this.domains = domains;
        this.state = state;
        this.targets = targets;
    }

    public TenantDirectorySnapshot build(long afterVersion) {
        boolean delta = afterVersion >= 0;
        long currentVersion = state.findById((short) 1)
                .map(TenantDirectoryState::getCurrentVersion)
                .orElse(0L);
        Map<String, DeploymentTargetEntity> targetsById = targets.findAll().stream()
                .collect(Collectors.toMap(DeploymentTargetEntity::getId, Function.identity()));
        List<TenantDomainControl> candidates = delta
                ? domains.findByDirectoryVersionGreaterThanOrderByDirectoryVersion(afterVersion)
                : domains.findByStatus(DomainStatus.ACTIVE);

        List<TenantDirectoryEntry> activeEntries = new ArrayList<>();
        List<String> removedHostnames = new ArrayList<>();

        for (TenantDomainControl domain : candidates) {
            DeploymentTargetEntity target = domain.getTargetId() == null
                    ? null
                    : targetsById.get(domain.getTargetId());
            boolean targetRoutable = domain.getTargetId() == null
                    || (target != null && target.getStatus().isRoutable());
            if (domain.getStatus() == DomainStatus.ACTIVE && targetRoutable) {
                DeploymentTargetType targetType = target == null
                        ? DeploymentTargetType.SHARED_POOL
                        : target.getTargetType();
                activeEntries.add(new TenantDirectoryEntry(
                        domain.getDomain(),
                        domain.getTenantId(),
                        domain.getFrontendOrigin(),
                        targetType,
                        domain.getTargetId(),
                        domain.getDirectoryVersion()));
            } else if (delta) {
                removedHostnames.add(domain.getDomain());
            }
        }
        return new TenantDirectorySnapshot(
                currentVersion,
                delta,
                List.copyOf(activeEntries),
                List.copyOf(removedHostnames));
    }
}
