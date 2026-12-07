package com.rafaga.backend.identity.application.service.user;

import com.rafaga.backend.common.application.tenant.TenantContext;
import com.rafaga.backend.identity.application.exception.CrossTenantAccessException;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.InvalidCredentialsException;
import com.rafaga.backend.identity.application.port.AuthenticationPort;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class UserSessionAuthenticator {
    private static final Logger log = LoggerFactory.getLogger(UserSessionAuthenticator.class);

    private final AuthenticationPort authenticationPort;
    private final UserProfileSynchronizer synchronizer;

    public UserSessionAuthenticator(AuthenticationPort authenticationPort, UserProfileSynchronizer synchronizer) {
        this.authenticationPort = authenticationPort;
        this.synchronizer = synchronizer;
    }

    public AuthenticationTokens authenticateUser(String username, String password) {
        boolean domainBound = TenantContext.isSet();
        String requestedTenantId = domainBound ? TenantContext.getCurrentTenantId() : null;
        try {
            AuthenticationTokens tokens = authenticationPort.login(username, password);
            IdentityProfile profile = authenticationPort.getUserInfo(tokens.accessToken());
            if (domainBound) {
                synchronizer.synchronizeProfileInTransaction(requestedTenantId, profile);
                log.info("event=auth.login outcome=SUCCESS tenantId={}", requestedTenantId);
            } else {
                String profileTenantId = profile.tenantId();
                if (profileTenantId != null && !profileTenantId.isBlank()) {
                    synchronizer.verifyActiveTenant(profileTenantId);
                    synchronizer.synchronizeProfileInTenant(profileTenantId, profile);
                }
                log.info("event=auth.login outcome=SUCCESS mode=dashboard tenantId={}",
                        profileTenantId != null ? profileTenantId : "platform");
            }
            return tokens;
        } catch (InvalidCredentialsException exception) {
            log.warn("event=auth.login outcome=INVALID_CREDENTIALS tenantId={}",
                    requestedTenantId != null ? requestedTenantId : "dashboard");
            throw exception;
        } catch (CrossTenantAccessException exception) {
            log.warn("event=auth.login outcome=CROSS_TENANT_DENIED tenantId={}",
                    requestedTenantId != null ? requestedTenantId : "dashboard");
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.login outcome=IDP_UNAVAILABLE tenantId={}",
                    requestedTenantId != null ? requestedTenantId : "dashboard");
            throw exception;
        }
    }

    public AuthenticationTokens refreshSession(String refreshToken) {
        boolean domainBound = TenantContext.isSet();
        String requestedTenantId = domainBound ? TenantContext.getCurrentTenantId() : null;
        try {
            AuthenticationTokens tokens = authenticationPort.refresh(refreshToken);
            IdentityProfile profile = authenticationPort.getUserInfo(tokens.accessToken());
            if (domainBound) {
                if (profile.tenantId() != null && !requestedTenantId.equals(profile.tenantId())) {
                    throw new CrossTenantAccessException();
                }
                synchronizer.verifyUserNotDisabledInTransaction(requestedTenantId, profile.keycloakId());
            } else if (profile.tenantId() != null && !profile.tenantId().isBlank()) {
                synchronizer.verifyActiveTenant(profile.tenantId());
                synchronizer.verifyUserNotDisabledInTenant(profile.tenantId(), profile.keycloakId());
            }
            log.info("event=auth.refresh outcome=SUCCESS tenantId={}",
                    requestedTenantId != null ? requestedTenantId : profile.tenantId());
            return tokens;
        } catch (InvalidCredentialsException exception) {
            log.warn("event=auth.refresh outcome=INVALID_CREDENTIALS");
            throw exception;
        } catch (CrossTenantAccessException exception) {
            log.warn("event=auth.refresh outcome=CROSS_TENANT_DENIED");
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.refresh outcome=IDP_UNAVAILABLE");
            throw exception;
        }
    }

    public void logoutSession(String refreshToken) {
        try {
            authenticationPort.logout(refreshToken);
            log.info("event=auth.logout outcome=SUCCESS");
        } catch (InvalidCredentialsException exception) {
            log.warn("event=auth.logout outcome=INVALID_CREDENTIALS");
            throw exception;
        } catch (IdentityProviderUnavailableException exception) {
            log.warn("event=auth.logout outcome=IDP_UNAVAILABLE");
            throw exception;
        }
    }
}
