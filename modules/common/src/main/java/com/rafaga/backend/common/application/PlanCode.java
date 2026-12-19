package com.rafaga.backend.common.application;

import java.util.Locale;

/** Canonical commercial plan identifiers shared across tenant and billing modules. */
public enum PlanCode {
    STARTER("starter", "Starter", "Plan inicial para tiendas en crecimiento"),
    PRO("pro", "Pro", "Plan profesional con analítica y mayor capacidad"),
    ENTERPRISE("enterprise", "Enterprise", "Plan empresarial con dominio personalizado y alta capacidad");

    private final String id;
    private final String displayName;
    private final String description;

    PlanCode(String id, String displayName, String description) {
        this.id = id;
        this.displayName = displayName;
        this.description = description;
    }

    public String id() {
        return id;
    }

    public String displayName() {
        return displayName;
    }

    public String description() {
        return description;
    }

    public static PlanCode defaultPlan() {
        return STARTER;
    }

    public static PlanCode fromId(String planId) {
        if (planId == null || planId.isBlank()) {
            return defaultPlan();
        }
        return switch (planId.trim().toLowerCase(Locale.ROOT)) {
            case "pro", "professional" -> PRO;
            case "enterprise" -> ENTERPRISE;
            default -> STARTER;
        };
    }
}
