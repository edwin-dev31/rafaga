package com.rafaga.backend.identity.infrastructure.keycloak;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.rafaga.backend.common.application.LogSanitizer;
import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import com.rafaga.backend.identity.application.exception.PasswordPolicyViolationException;
import com.rafaga.backend.identity.application.exception.UserAlreadyExistsException;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.IdentityUserSummary;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.domain.model.UserRole;
import java.net.URI;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

final class KeycloakAdminUserClient {
    private static final Logger log = LoggerFactory.getLogger(KeycloakAdminUserClient.class);
    private static final ParameterizedTypeReference<List<Map<String, Object>>> USER_LIST_TYPE =
            new ParameterizedTypeReference<>() { };

    private final KeycloakEndpointResolver endpoints;
    private final KeycloakOidcClient oidcClient;
    private final KeycloakRoleClient roleClient;
    private final RestClient restClient;

    KeycloakAdminUserClient(
            KeycloakEndpointResolver endpoints,
            KeycloakOidcClient oidcClient,
            KeycloakRoleClient roleClient,
            RestClient restClient) {
        this.endpoints = endpoints;
        this.oidcClient = oidcClient;
        this.roleClient = roleClient;
        this.restClient = restClient;
    }

    IdentityProfile registerUser(String tenantId, UserRegistration registration, UserRole role) {
        UserRole effectiveRole = UserRole.orDefault(role);
        boolean platformScoped = effectiveRole.isPlatformScoped() || tenantId == null || tenantId.isBlank();
        String effectiveTenantId = platformScoped ? null : tenantId;
        String safeTenantId = platformScoped ? "platform" : LogSanitizer.sanitize(tenantId);
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.provision", safeTenantId);
        KeycloakUserRegistration payload = new KeycloakUserRegistration(
                registration.username(),
                registration.firstName(),
                registration.lastName(),
                registration.email(),
                effectiveTenantId,
                registration.password());
        ResponseEntity<Void> response;
        try {
            response = restClient.post()
                    .uri(endpoints.adminUsersUri())
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Conflict exception) {
            log.warn("event=keycloak.provision outcome=CONFLICT tenantId={}", safeTenantId);
            throw new UserAlreadyExistsException();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.provision outcome=IDP_UNAVAILABLE tenantId={} reason=user_create_failed",
                    safeTenantId);
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        }
        String keycloakId = identifierFrom(response.getHeaders().getLocation());
        try {
            roleClient.assignRealmRole(adminAccessToken, keycloakId, effectiveRole.roleName());
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.provision outcome=ROLE_ASSIGNMENT_FAILED tenantId={}", safeTenantId);
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        }
        log.info("event=keycloak.provision outcome=SUCCESS tenantId={} role={}", safeTenantId, effectiveRole.roleName());
        return new IdentityProfile(keycloakId, registration.username(), registration.email(), effectiveTenantId);
    }

    void setUserEnabled(String keycloakId, boolean enabled) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.user_status");
        try {
            restClient.put()
                    .uri(endpoints.adminUserUri(keycloakId))
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("enabled", enabled))
                    .retrieve()
                    .toBodilessEntity();
            if (!enabled) {
                restClient.post()
                        .uri(endpoints.adminUserLogoutUri(keycloakId))
                        .headers(headers -> headers.setBearerAuth(adminAccessToken))
                        .retrieve()
                        .toBodilessEntity();
            }
            log.info("event=keycloak.user_status outcome=SUCCESS enabled={}", enabled);
        } catch (HttpClientErrorException.NotFound exception) {
            throw new IdentityResourceNotFoundException("User", keycloakId);
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.user_status outcome=IDP_UNAVAILABLE enabled={}", enabled);
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    void updatePassword(String keycloakId, String newPassword, boolean temporary) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.password_update");
        try {
            restClient.put()
                    .uri(endpoints.adminResetPasswordUri(keycloakId))
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new KeycloakCredential("password", newPassword, temporary))
                    .retrieve()
                    .toBodilessEntity();
            log.info("event=keycloak.password_update outcome=SUCCESS");
        } catch (HttpClientErrorException.NotFound exception) {
            throw new IdentityResourceNotFoundException("User", keycloakId);
        } catch (HttpClientErrorException.BadRequest exception) {
            log.warn("event=keycloak.password_update outcome=POLICY_VIOLATION");
            throw new PasswordPolicyViolationException("Password does not meet security policy requirements");
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.password_update outcome=IDP_UNAVAILABLE reason=reset_password_failed");
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    Optional<IdentityUserSummary> findUserByEmail(String email) {
        if (email == null || email.isBlank()) {
            return Optional.empty();
        }
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.user_lookup_email");
        try {
            List<Map<String, Object>> users = restClient.get()
                    .uri(endpoints.adminUsersUri() + "?email={email}&exact=true", email.trim())
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .retrieve()
                    .body(USER_LIST_TYPE);
            if (users == null || users.isEmpty()) {
                return Optional.empty();
            }
            return toUserSummary(users.get(0), email.trim());
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.user_lookup_email outcome=IDP_UNAVAILABLE");
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    void revokeUserSessions(String keycloakId) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.user_logout");
        try {
            restClient.post()
                    .uri(endpoints.adminUserLogoutUri(keycloakId))
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .retrieve()
                    .toBodilessEntity();
            log.info("event=keycloak.user_logout outcome=SUCCESS");
        } catch (HttpClientErrorException.NotFound exception) {
            throw new IdentityResourceNotFoundException("User", keycloakId);
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.user_logout outcome=IDP_UNAVAILABLE");
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    void updateUserProfile(String keycloakId, String firstName, String lastName, String email) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.profile_update");
        Map<String, Object> body = new LinkedHashMap<>();
        if (firstName != null) {
            body.put("firstName", firstName);
        }
        if (lastName != null) {
            body.put("lastName", lastName);
        }
        if (email != null) {
            body.put("email", email);
        }
        try {
            restClient.put()
                    .uri(endpoints.adminUserUri(keycloakId))
                    .headers(headers -> headers.setBearerAuth(adminAccessToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .toBodilessEntity();
            log.info("event=keycloak.profile_update outcome=SUCCESS");
        } catch (HttpClientErrorException.NotFound exception) {
            throw new IdentityResourceNotFoundException("User", keycloakId);
        } catch (HttpClientErrorException.Conflict exception) {
            throw new UserAlreadyExistsException(email);
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.profile_update outcome=IDP_UNAVAILABLE");
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    private static Optional<IdentityUserSummary> toUserSummary(Map<String, Object> match, String fallbackEmail) {
        String id = stringOrNull(match.get("id"));
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new IdentityUserSummary(
                id,
                stringOrNull(match.get("username")),
                stringOrNull(match.get("firstName")),
                stringOrNull(match.get("lastName")),
                match.get("email") != null ? String.valueOf(match.get("email")) : fallbackEmail,
                Boolean.TRUE.equals(match.get("enabled")),
                extractTenantId(match.get("attributes"))));
    }

    private static String extractTenantId(Object attributesObj) {
        if (!(attributesObj instanceof Map<?, ?> attributes)) {
            return null;
        }
        Object tenantAttr = attributes.get("tenant_id");
        if (tenantAttr instanceof Collection<?> values) {
            for (Object value : values) {
                String candidate = stringOrNull(value);
                if (candidate != null && !candidate.isBlank()) {
                    return candidate;
                }
            }
        } else {
            String candidate = stringOrNull(tenantAttr);
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }

    private static String stringOrNull(Object value) {
        return value != null ? String.valueOf(value) : null;
    }

    private static String identifierFrom(URI location) {
        if (location == null || location.getPath() == null) {
            throw new IllegalStateException("Keycloak did not return the created user location");
        }
        int separator = location.getPath().lastIndexOf('/');
        if (separator < 0 || separator == location.getPath().length() - 1) {
            throw new IllegalStateException("Keycloak returned an invalid created user location");
        }
        return location.getPath().substring(separator + 1);
    }

    private record KeycloakUserRegistration(
            String username,
            String firstName,
            String lastName,
            String email,
            @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, List<String>> attributes,
            boolean enabled,
            boolean emailVerified,
            List<KeycloakCredential> credentials) {
        private KeycloakUserRegistration(
                String username,
                String firstName,
                String lastName,
                String email,
                String tenantId,
                String password) {
            this(
                    username,
                    firstName,
                    lastName,
                    email,
                    tenantId == null ? null : Map.of("tenant_id", List.of(tenantId)),
                    true,
                    true,
                    List.of(new KeycloakCredential(password)));
        }
    }

    private record KeycloakCredential(String type, String value, boolean temporary) {
        private KeycloakCredential(String password) {
            this("password", password, false);
        }
    }
}
