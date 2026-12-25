package com.rafaga.backend.tenant.infrastructure.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.rafaga.backend.tenant.application.service.TenantSuperAdminAccessService;
import com.rafaga.backend.tenant.application.service.TenantSuperAdminAccessService.AccessSnapshot;
import com.rafaga.backend.tenant.infrastructure.web.TenantSuperAdminAccessController.GrantSuperAdminAccessRequest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

class SuperAdminTenantAdminAccessFilterTest {

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @SuppressWarnings("unchecked")
    void blocksUnauthorizedSuperAdminAndAllowsOwnerOrDelegate() throws Exception {
        TenantSuperAdminAccessService service = mock(TenantSuperAdminAccessService.class);
        ObjectProvider<TenantSuperAdminAccessService> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(service);
        SuperAdminTenantAdminAccessFilter filter = new SuperAdminTenantAdminAccessFilter(provider);

        when(service.hasAdminManagementAccess("tenant-1", "sa-other")).thenReturn(false);
        when(service.hasAdminManagementAccess("tenant-1", "sa-owner")).thenReturn(true);

        // Unauthorized SUPER_ADMIN gets 403 on /api/admin/tenants/tenant-1/users
        setSuperAdminAuth("sa-other");
        MockHttpServletRequest reqDenied = new MockHttpServletRequest("POST", "/api/admin/tenants/tenant-1/users");
        MockHttpServletResponse resDenied = new MockHttpServletResponse();
        filter.doFilter(reqDenied, resDenied, new MockFilterChain());
        assertThat(resDenied.getStatus()).isEqualTo(403);

        // Owner SUPER_ADMIN passes through
        setSuperAdminAuth("sa-owner");
        MockHttpServletRequest reqAllowed = new MockHttpServletRequest("POST", "/api/admin/tenants/tenant-1/users");
        MockHttpServletResponse resAllowed = new MockHttpServletResponse();
        filter.doFilter(reqAllowed, resAllowed, new MockFilterChain());
        assertThat(resAllowed.getStatus()).isEqualTo(200);

        // Collection path /api/admin/tenants is not filtered
        MockHttpServletRequest reqList = new MockHttpServletRequest("GET", "/api/admin/tenants");
        MockHttpServletResponse resList = new MockHttpServletResponse();
        filter.doFilter(reqList, resList, new MockFilterChain());
        assertThat(resList.getStatus()).isEqualTo(200);
    }

    @Test
    void controllerDelegatesGetGrantAndRevokeUsingJwtSubject() {
        TenantSuperAdminAccessService service = mock(TenantSuperAdminAccessService.class);
        TenantSuperAdminAccessController controller = new TenantSuperAdminAccessController(service);
        AccessSnapshot snap = new AccessSnapshot("t-1", "sa-owner", List.of());
        when(service.getAccess("t-1", "sa-owner")).thenReturn(snap);
        when(service.grantAccess("t-1", "sa-2", "sa-owner")).thenReturn(snap);
        when(service.revokeAccess("t-1", "sa-2", "sa-owner")).thenReturn(snap);

        JwtAuthenticationToken auth = buildSuperAdminAuth("sa-owner");
        assertThat(controller.getAccess("t-1", auth)).isEqualTo(snap);
        assertThat(controller.grantAccess("t-1", new GrantSuperAdminAccessRequest("sa-2"), auth)).isEqualTo(snap);
        assertThat(controller.revokeAccess("t-1", "sa-2", auth)).isEqualTo(snap);
        verify(service).grantAccess("t-1", "sa-2", "sa-owner");
        verify(service).revokeAccess("t-1", "sa-2", "sa-owner");
    }

    private static void setSuperAdminAuth(String sub) {
        SecurityContextHolder.getContext().setAuthentication(buildSuperAdminAuth(sub));
    }

    private static JwtAuthenticationToken buildSuperAdminAuth(String sub) {
        Jwt jwt = new Jwt("tok", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "none"), Map.of("sub", sub));
        return new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN")));
    }
}
