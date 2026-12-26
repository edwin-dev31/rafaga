package com.rafaga.backend.tenant.infrastructure.web;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.rafaga.backend.tenant.application.service.DomainActivationWorker;
import com.rafaga.backend.tenant.application.service.TenantDirectoryService;
import com.rafaga.backend.tenant.domain.model.DeploymentTargetType;
import com.rafaga.backend.tenant.domain.model.DomainOperationState;
import com.rafaga.backend.tenant.domain.model.DomainStatus;
import com.rafaga.backend.tenant.domain.model.TenantDomainView;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class TenantRoutingAdminControllerTest {
    private static final Instant NOW = Instant.parse("2026-12-26T15:00:00Z");

    @Test
    void verifyDelegatesToDomainActivationWorkerWhenAvailable() throws Exception {
        TenantDirectoryService directory = mock(TenantDirectoryService.class);
        DomainActivationWorker worker = mock(DomainActivationWorker.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<DomainActivationWorker> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(worker);
        when(worker.verifyDomainNow("tenant-1", "shop.example.test")).thenReturn(sampleView(DomainStatus.ACTIVE));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantRoutingAdminController(directory, provider)).build();

        mvc.perform(post("/api/admin/tenants/tenant-1/domains/shop.example.test/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hostname").value("shop.example.test"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        verify(worker).verifyDomainNow("tenant-1", "shop.example.test");
    }

    @Test
    void verifyFallsBackToDirectoryDomainWhenActivationWorkerIsAbsent() throws Exception {
        TenantDirectoryService directory = mock(TenantDirectoryService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<DomainActivationWorker> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        when(directory.domain("tenant-1", "shop.example.test")).thenReturn(sampleView(DomainStatus.OWNERSHIP_PENDING));

        MockMvc mvc = MockMvcBuilders.standaloneSetup(new TenantRoutingAdminController(directory, provider)).build();

        mvc.perform(post("/api/admin/tenants/tenant-1/domains/shop.example.test/verify"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hostname").value("shop.example.test"))
                .andExpect(jsonPath("$.status").value("OWNERSHIP_PENDING"));

        verify(directory).domain("tenant-1", "shop.example.test");
    }

    private static TenantDomainView sampleView(DomainStatus status) {
        return new TenantDomainView(
                "tenant-1",
                "shop.example.test",
                status,
                "https://ui.example.test",
                "shared-pool",
                DeploymentTargetType.SHARED_POOL,
                5L,
                NOW,
                NOW,
                status == DomainStatus.ACTIVE ? NOW : null,
                null,
                DomainOperationState.SUCCEEDED,
                NOW,
                "_cf.shop.example.test",
                "tok-123",
                null,
                "NONE");
    }
}
