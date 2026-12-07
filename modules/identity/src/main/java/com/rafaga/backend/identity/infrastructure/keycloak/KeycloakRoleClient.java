package com.rafaga.backend.identity.infrastructure.keycloak;

import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.exception.IdentityResourceNotFoundException;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

final class KeycloakRoleClient {
    private static final Logger log = LoggerFactory.getLogger(KeycloakRoleClient.class);
    private static final Set<String> MANAGED_ROLES = Set.of("SUPER_ADMIN", "STORE_MANAGER", "CUSTOMER");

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

    List<String> getUserRoles(String keycloakId) {
        return getUserRolesBatch(List.of(keycloakId)).getOrDefault(keycloakId, List.of());
    }

    Map<String, List<String>> getUserRolesBatch(Collection<String> keycloakIds) {
        if (keycloakIds == null || keycloakIds.isEmpty()) {
            return Map.of();
        }
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.roles_lookup");
        Map<String, List<String>> rolesByUser = new LinkedHashMap<>();
        for (String keycloakId : keycloakIds) {
            if (keycloakId == null || keycloakId.isBlank() || rolesByUser.containsKey(keycloakId)) {
                continue;
            }
            rolesByUser.put(keycloakId, fetchManagedRolesOrEmpty(adminAccessToken, keycloakId));
        }
        return rolesByUser;
    }

    List<String> replaceUserRoles(String keycloakId, List<String> targetRoles) {
        String adminAccessToken = oidcClient.requestAdminAccessToken("keycloak.roles_update");
        try {
            List<KeycloakRole> currentManaged = fetchAssignedManagedRoleObjects(adminAccessToken, keycloakId);
            Set<String> targetSet = Set.copyOf(targetRoles);
            Set<String> currentNames = currentManaged.stream()
                    .map(KeycloakRole::name)
                    .collect(Collectors.toSet());

            List<KeycloakRole> toRemove = currentManaged.stream()
                    .filter(role -> !targetSet.contains(role.name()))
                    .toList();
            if (!toRemove.isEmpty()) {
                restClient.method(HttpMethod.DELETE)
                        .uri(endpoints.adminRoleUri(keycloakId))
                        .headers(headers -> headers.setBearerAuth(adminAccessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(toRemove)
                        .retrieve()
                        .toBodilessEntity();
            }

            List<KeycloakRole> toAdd = targetRoles.stream()
                    .filter(roleName -> !currentNames.contains(roleName))
                    .map(roleName -> fetchRealmRole(adminAccessToken, roleName))
                    .toList();
            if (!toAdd.isEmpty()) {
                restClient.post()
                        .uri(endpoints.adminRoleUri(keycloakId))
                        .headers(headers -> headers.setBearerAuth(adminAccessToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(toAdd)
                        .retrieve()
                        .toBodilessEntity();
            }
            log.info("event=keycloak.roles_update outcome=SUCCESS roles={}", targetRoles);
            return List.copyOf(targetRoles);
        } catch (HttpClientErrorException.NotFound exception) {
            throw new IdentityResourceNotFoundException("User", keycloakId);
        } catch (ResourceAccessException | HttpServerErrorException exception) {
            log.warn("event=keycloak.roles_update outcome=IDP_UNAVAILABLE reason=role_update_failed");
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

    private List<String> fetchManagedRolesOrEmpty(String adminAccessToken, String keycloakId) {
        try {
            return fetchAssignedManagedRoleObjects(adminAccessToken, keycloakId).stream()
                    .map(KeycloakRole::name)
                    .sorted()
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
                .filter(role -> role != null && role.name() != null && MANAGED_ROLES.contains(role.name()))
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

    private record KeycloakRole(String id, String name) {
    }
}
