package com.rafaga.backend.tenant.infrastructure.web;

import com.rafaga.backend.tenant.application.service.TenantSuperAdminAccessService;
import com.rafaga.backend.tenant.application.service.TenantSuperAdminAccessService.AccessSnapshot;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Owner-only endpoints for granting and revoking delegated SUPER_ADMIN access to a specific tenant.
 */
@RestController
@RequestMapping("/api/admin/tenants/{tenantId}/super-admin-access")
public class TenantSuperAdminAccessController {
    private final TenantSuperAdminAccessService accessService;

    public TenantSuperAdminAccessController(TenantSuperAdminAccessService accessService) {
        this.accessService = accessService;
    }

    @GetMapping
    public AccessSnapshot getAccess(
            @PathVariable("tenantId") String tenantId,
            Authentication authentication) {
        return accessService.getAccess(tenantId, extractSubject(authentication));
    }

    @PostMapping
    public AccessSnapshot grantAccess(
            @PathVariable("tenantId") String tenantId,
            @Valid @RequestBody GrantSuperAdminAccessRequest request,
            Authentication authentication) {
        return accessService.grantAccess(tenantId, request.superAdminKeycloakId(), extractSubject(authentication));
    }

    @DeleteMapping("/{superAdminKeycloakId}")
    public AccessSnapshot revokeAccess(
            @PathVariable("tenantId") String tenantId,
            @PathVariable("superAdminKeycloakId") String superAdminKeycloakId,
            Authentication authentication) {
        return accessService.revokeAccess(tenantId, superAdminKeycloakId, extractSubject(authentication));
    }

    static String extractSubject(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof Jwt jwt) {
            return jwt.getSubject();
        }
        return authentication != null ? authentication.getName() : null;
    }

    public record GrantSuperAdminAccessRequest(@NotBlank String superAdminKeycloakId) {
    }
}
