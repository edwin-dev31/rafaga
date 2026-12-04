package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.tenant.application.PlanLimitsDefaults;
import com.rafaga.backend.tenant.application.TenantLimits;
import com.rafaga.backend.tenant.application.plan.PlanFeatureDefaults;
import java.time.Instant;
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
        return List.of(
                buildPlan("starter", "Starter", "Plan inicial para tiendas en crecimiento", now),
                buildPlan("pro", "Pro", "Plan profesional con analítica y mayor capacidad", now),
                buildPlan("enterprise", "Enterprise", "Plan empresarial con dominio personalizado y alta capacidad", now));
    }

    private PlanDefinitionResponse buildPlan(String id, String name, String description, Instant now) {
        TenantLimits limits = PlanLimitsDefaults.forPlan("default", id, now);
        return new PlanDefinitionResponse(
                id,
                name,
                description,
                featureDefaults.featuresFor(id),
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
