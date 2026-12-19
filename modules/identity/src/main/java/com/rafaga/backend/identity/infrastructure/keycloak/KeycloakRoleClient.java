package com.rafaga.backend.identity.infrastructure.keycloak;

import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.port.RoleUserSummary;
import com.rafaga.backend.identity.domain.model.UserRole;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

final class KeycloakRoleClient {
    private static final Logger log = LoggerFactory.getLogger(KeycloakRoleClient.class);
    private static final int ROLE_USERS_PAGE_SIZE = 100;
    private static final int MAX_ROLE_USER_PAGES = 50;
    private static final ParameterizedTypeReference<List<Map<String, Object>>> USER_LIST_TYPE =
            new ParameterizedTypeReference<>() { };

    private final KeycloakEndpointResolver endpoints;
    private final KeycloakOidcClient oidcClient;
    private final RestClient restClient;

    KeycloakRoleClient(
            KeycloakEndpointResolver endpoints,
            KeycloakOidcClient oidcClient,
            RestClient restClient) {
        this.endpoints = endpoints;
        this.oidcClient = oidcClient;
        this.restClient = restClient;
    }

    List<UserRole> getUserRoles(String keycloakId) {
        return getUserRolesBatch(List.of(keycloakId)).getOrDefault(keycloakId, List.of());
    }

    Map<String, List<UserRole>> getUserRolesBatch(Collection<String> keycloakIds) {
        if (keycloakIds == null || keycloakIds.isEmpty()) {
            return Map.of();
        }
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.roles_lookup");
        Map<String, List<UserRole>> rolesByUser = new LinkedHashMap<>();
        for (String keycloakId : keycloakIds) {
            if (keycloakId == null || keycloakId.isBlank() || rolesByUser.containsKey(keycloakId)) {
                continue;
            }
            rolesByUser.put(keycloakId, fetchManagedRolesOrEmpty(adminAccessToken, keycloakId));
        }
        return rolesByUser;
    }

    List<RoleUserSummary> listUsersByRole(UserRole role) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.role_users_lookup");
        List<RoleUserSummary> results = new ArrayList<>();
        try {
            for (int page = 0; page < MAX_ROLE_USER_PAGES; page++) {
                int first = page * ROLE_USERS_PAGE_SIZE;
                List<Map<String, Object>> batch = restClient.get()
                        .uri(endpoints.realmRoleUsersUri(role.roleName())
                                + "?briefRepresentation=false&first={first}&max={max}",
                                first, ROLE_USERS_PAGE_SIZE)
                        .headers(headers -> headers.setBearerAuth(adminAccessToken))
                        .retrieve()
                        .body(USER_LIST_TYPE);
                if (batch == null || batch.isEmpty()) {
                    break;
                }
                for (Map<String, Object> entry : batch) {
                    RoleUserSummary summary = toRoleUserSummary(entry);
                    if (summary != null) {
                        results.add(summary);
                    }
                }
                if (batch.size() < ROLE_USERS_PAGE_SIZE) {
                    break;
                }
            }
            return List.copyOf(results);
        } catch (HttpClientErrorException.NotFound exception) {
            return List.of();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.role_users_lookup outcome=IDP_UNAVAILABLE role={}", role.roleName());
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    void assignRealmRole(String adminAccessToken, String keycloakId, String roleName) {
        KeycloakRole role = fetchRealmRole(adminAccessToken, roleName);
        restClient.post()
                .uri(endpoints.adminRoleUri(keycloakId))
                .headers(headers -> headers.setBearerAuth(adminAccessToken))
                .contentType(MediaType.APPLICATION_JSON)
                .body(List.of(role))
                .retrieve()
                .toBodilessEntity();
    }

    private List<UserRole> fetchManagedRolesOrEmpty(String adminAccessToken, String keycloakId) {
        try {
            return fetchAssignedManagedRoleObjects(adminAccessToken, keycloakId).stream()
                    .map(role -> UserRole.findByRoleName(role.name()))
                    .flatMap(java.util.Optional::stream)
                    .sorted(Comparator.comparing(UserRole::roleName))
                    .toList();
        } catch (HttpClientErrorException.NotFound exception) {
            return List.of();
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.roles_lookup outcome=IDP_UNAVAILABLE reason=role_fetch_failed");
            throw new IdentityProviderUnavailableException("Identity provider is temporarily unavailable", exception);
        } catch (HttpClientErrorException exception) {
            throw new IllegalStateException("Keycloak returned an error: " + exception.getStatusCode(), exception);
        }
    }

    private List<KeycloakRole> fetchAssignedManagedRoleObjects(String adminAccessToken, String keycloakId) {
        KeycloakRole[] assigned = restClient.get()
                .uri(endpoints.adminRoleUri(keycloakId))
                .headers(headers -> headers.setBearerAuth(adminAccessToken))
                .retrieve()
                .body(KeycloakRole[].class);
        if (assigned == null || assigned.length == 0) {
            return List.of();
        }
        return Arrays.stream(assigned)
                .filter(role -> role != null && UserRole.isManagedRoleName(role.name()))
                .toList();
    }

    private KeycloakRole fetchRealmRole(String adminAccessToken, String roleName) {
        return Objects.requireNonNull(
                restClient.get()
                        .uri(endpoints.realmRoleUri(roleName))
                        .headers(headers -> headers.setBearerAuth(adminAccessToken))
                        .retrieve()
                        .body(KeycloakRole.class),
                "Keycloak returned an empty role response");
    }

    private static RoleUserSummary toRoleUserSummary(Map<String, Object> entry) {
        if (entry == null) {
            return null;
        }
        String id = KeycloakUserAttributes.stringOrNull(entry.get("id"));
        String username = KeycloakUserAttributes.stringOrNull(entry.get("username"));
        if (id == null || id.isBlank() || username == null || username.isBlank()) {
            return null;
        }
        String email = KeycloakUserAttributes.stringOrNull(entry.get("email"));
        boolean enabled = Boolean.TRUE.equals(entry.get("enabled"));
        String tenantId = KeycloakUserAttributes.extractTenantId(entry.get("attributes"));
        return new RoleUserSummary(id, username, email, enabled, tenantId);
    }

    private record KeycloakRole(String id, String name) {
    }
}
