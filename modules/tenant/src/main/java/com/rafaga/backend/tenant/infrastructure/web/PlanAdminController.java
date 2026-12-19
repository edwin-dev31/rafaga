package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.common.application.PlanCode;
import com.rafaga.backend.tenant.application.PlanLimitsDefaults;
import com.rafaga.backend.tenant.application.TenantLimits;
import com.rafaga.backend.tenant.application.plan.PlanFeatureDefaults;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/admin/plans")
public class PlanAdminController {
    private final PlanFeatureDefaults featureDefaults;

    public PlanAdminController(PlanFeatureDefaults featureDefaults) {
        this.featureDefaults = featureDefaults;
    }

    @GetMapping
    public List<PlanDefinitionResponse> list() {
        Instant now = Instant.now();
        return Arrays.stream(PlanCode.values())
                .map(plan -> buildPlan(plan, now))
                .toList();
    }

    private PlanDefinitionResponse buildPlan(PlanCode plan, Instant now) {
        TenantLimits limits = PlanLimitsDefaults.forPlan("default", plan.id(), now);
        return new PlanDefinitionResponse(
                plan.id(),
                plan.displayName(),
                plan.description(),
                featureDefaults.featuresFor(plan.id()),
                new PlanLimitsResponse(
                        limits.maxProducts(),
                        limits.maxAssets(),
                        limits.maxStorageBytes(),
                        limits.maxAdminUsers(),
                        limits.maxDomains()));
    }

    public record PlanDefinitionResponse(
            String id,
            String name,
            String description,
            Map<String, Boolean> defaultFeatureFlags,
            PlanLimitsResponse defaultLimits) {
    }

    public record PlanLimitsResponse(
            int maxProducts,
            long maxAssets,
            long maxStorageBytes,
            int maxAdminUsers,
            int maxDomains) {
    }
}
