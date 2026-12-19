package com.rafaga.backend.tenant.application.plan;

import com.rafaga.backend.common.application.PlanCode;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
class DefaultPlanFeatureDefaults implements PlanFeatureDefaults {
    @Override
    public Map<String, Boolean> featuresFor(String planId) {
        return switch (PlanCode.fromId(planId)) {
            case PRO -> Map.of(
                    "catalog", true,
                    "inventory", true,
                    "orders", true,
                    "analytics", true);
            case ENTERPRISE -> Map.of(
                    "catalog", true,
                    "inventory", true,
                    "orders", true,
                    "analytics", true,
                    "custom-domain", true);
            case STARTER -> Map.of(
                    "catalog", true,
                    "inventory", true,
                    "orders", true,
                    "analytics", false);
        };
    }
}
