package com.rafaga.backend.billing.infrastructure.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.rafaga.backend.billing.application.port.out.TenantSummary;
import com.rafaga.backend.tenant.application.port.TenantRegistry;
import com.rafaga.backend.tenant.domain.model.DeploymentMode;
import com.rafaga.backend.tenant.domain.model.TenantConfig;
import com.rafaga.backend.tenant.domain.model.TenantStatus;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class MonolithTenantLookupAdapterTest {

    @Test
    void mapsExistingTenantConfigToTenantSummary() {
        TenantRegistry registry = mock(TenantRegistry.class);
        TenantConfig config = new TenantConfig(
                "tienda-demo",
                "Tienda Demo",
                List.of("demo.rafaga.app"),
                DeploymentMode.SHARED_DB,
                null,
                "starter",
                TenantStatus.ACTIVE,
                Map.of());
        when(registry.findById("tienda-demo")).thenReturn(Optional.of(config));

        MonolithTenantLookupAdapter adapter = new MonolithTenantLookupAdapter(registry);
        Optional<TenantSummary> result = adapter.findById("tienda-demo");

        assertThat(result).contains(new TenantSummary("tienda-demo", "Tienda Demo", "starter", true));
        assertThat(adapter.findById("missing")).isEmpty();
    }
}
