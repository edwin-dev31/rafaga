package com.rafaga.backend.tenant.application.plan;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DefaultPlanFeatureDefaultsTest {
    private final DefaultPlanFeatureDefaults defaults = new DefaultPlanFeatureDefaults();

    @Test
    void returnsDefaultFeaturesForNullAndUnknownPlans() {
        assertThat(defaults.featuresFor(null))
                .containsEntry("catalog", true)
                .containsEntry("analytics", false);
        assertThat(defaults.featuresFor("starter"))
                .containsEntry("catalog", true)
                .containsEntry("analytics", false);
    }

    @Test
    void returnsPlanSpecificFeaturesForProAndEnterprise() {
        assertThat(defaults.featuresFor("PRO")).containsEntry("analytics", true);
        assertThat(defaults.featuresFor("enterprise")).containsEntry("custom-domain", true);
    }
}
