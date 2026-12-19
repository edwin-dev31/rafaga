package com.rafaga.backend.identity.infrastructure.keycloak;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.rafaga.backend.identity.application.exception.IdentityProviderUnavailableException;
import com.rafaga.backend.identity.application.port.AuthenticationTokens;
import com.rafaga.backend.identity.application.port.IdentityProfile;
import com.rafaga.backend.identity.application.port.RoleUserSummary;
import com.rafaga.backend.identity.application.port.UserRegistration;
import com.rafaga.backend.identity.domain.model.UserRole;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.client.RestClient;

class KeycloakAdapterSessionAndUserAdminTest {

    @Test
    void refreshesLogsOutAndTogglesUserEnabledStateInKeycloak() throws Exception {
        AtomicReference<String> tokenRequestBody = new AtomicReference<>();
        AtomicReference<String> logoutRequestBody = new AtomicReference<>();
        AtomicReference<String> userUpdateBody = new AtomicReference<>();
        AtomicBoolean adminSessionRevoked = new AtomicBoolean(false);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            String req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            tokenRequestBody.set(req);
            byte[] body = "{\"access_token\":\"new-access\",\"refresh_token\":\"new-refresh\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/realms/rafaga/protocol/openid-connect/logout", exchange -> {
            logoutRequestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.createContext("/admin/realms/rafaga/users/kc-99", exchange -> {
            if (exchange.getRequestURI().getPath().endsWith("/logout")) {
                adminSessionRevoked.set(true);
            } else {
                userUpdateBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            }
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter("http://127.0.0.1:" + port + "/realms/rafaga");

            AuthenticationTokens refreshed = adapter.refresh("old-refresh");
            assertThat(refreshed.accessToken()).isEqualTo("new-access");
            assertThat(refreshed.refreshToken()).isEqualTo("new-refresh");
            assertThat(tokenRequestBody.get()).contains("grant_type=refresh_token").contains("refresh_token=old-refresh");

            adapter.logout("new-refresh");
            assertThat(logoutRequestBody.get()).contains("refresh_token=new-refresh");

            adapter.setUserEnabled("kc-99", false);
            assertThat(userUpdateBody.get()).contains("\"enabled\":false");
            assertThat(adminSessionRevoked.get()).isTrue();
        } finally {
            server.stop(0);
        }
    }

    @Test
    void readsManagedRealmRolesInBatchWithoutTouchingDefaultKeycloakRoles() throws Exception {
        AtomicInteger adminTokenRequests = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            adminTokenRequests.incrementAndGet();
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/users/kc-99/role-mappings/realm", exchange -> {
            byte[] body = "[{\"id\":\"r1\",\"name\":\"STORE_MANAGER\"},{\"id\":\"r0\",\"name\":\"default-roles-rafaga\"}]"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/users/kc-missing/role-mappings/realm", exchange -> {
            exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter("http://127.0.0.1:" + port + "/realms/rafaga");

            Map<String, List<UserRole>> batch = adapter.getUserRolesBatch(List.of("kc-99", "kc-missing"));
            assertThat(batch.get("kc-99")).containsExactly(UserRole.STORE_MANAGER);
            assertThat(batch.get("kc-missing")).isEmpty();
            assertThat(adminTokenRequests.get()).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void usesAdminBaseUrlWhenConfiguredForUserProvisioningAndRoleAssignment() throws Exception {
        AtomicBoolean publicAdminHit = new AtomicBoolean(false);
        AtomicReference<String> createdUserBody = new AtomicReference<>();
        AtomicReference<String> assignedRoleBody = new AtomicReference<>();

        HttpServer publicAuthServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int publicPort = publicAuthServer.getAddress().getPort();
        publicAuthServer.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        publicAuthServer.createContext("/admin/", exchange -> {
            publicAdminHit.set(true);
            byte[] body = "Not found".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        HttpServer internalAdminServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int adminPort = internalAdminServer.getAddress().getPort();
        internalAdminServer.createContext("/admin/realms/rafaga/users", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/admin/realms/rafaga/users".equals(path)) {
                createdUserBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.getResponseHeaders().add("Location",
                        "http://127.0.0.1:" + adminPort + "/admin/realms/rafaga/users/kc-new-1");
                exchange.sendResponseHeaders(201, -1);
                exchange.close();
            } else if ("/admin/realms/rafaga/users/kc-new-1/role-mappings/realm".equals(path)) {
                assignedRoleBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        internalAdminServer.createContext("/admin/realms/rafaga/roles/STORE_MANAGER", exchange -> {
            byte[] body = "{\"id\":\"role-1\",\"name\":\"STORE_MANAGER\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });

        publicAuthServer.start();
        internalAdminServer.start();
        try {
            KeycloakAdapter adapter = adapter(
                    "http://127.0.0.1:" + publicPort + "/realms/rafaga",
                    "http://127.0.0.1:" + adminPort + "/");

            IdentityProfile profile = adapter.registerUser(
                    "tenant-tech",
                    new UserRegistration("tech-admin", "Tech", "Demo", "admin@breakspacehub.com", "Secret123!"),
                    UserRole.STORE_MANAGER);

            assertThat(publicAdminHit.get()).isFalse();
            assertThat(profile.keycloakId()).isEqualTo("kc-new-1");
            assertThat(profile.username()).isEqualTo("tech-admin");
            assertThat(profile.email()).isEqualTo("admin@breakspacehub.com");
            assertThat(profile.tenantId()).isEqualTo("tenant-tech");
            assertThat(createdUserBody.get()).contains("\"username\":\"tech-admin\"").contains("\"tenant-tech\"");
            assertThat(assignedRoleBody.get()).contains("STORE_MANAGER");
        } finally {
            publicAuthServer.stop(0);
            internalAdminServer.stop(0);
        }
    }

    @Test
    void provisionsSuperAdminWithoutTenantIdAttributeAndDefaultsPublicRegisterToCustomer() throws Exception {
        AtomicReference<String> superAdminUserBody = new AtomicReference<>();
        AtomicReference<String> customerUserBody = new AtomicReference<>();
        AtomicReference<String> lastAssignedRoleBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/users", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if ("/admin/realms/rafaga/users".equals(path)) {
                String req = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (req.contains("\"platform-owner\"")) {
                    superAdminUserBody.set(req);
                    exchange.getResponseHeaders().add("Location",
                            "http://127.0.0.1:" + port + "/admin/realms/rafaga/users/kc-super-1");
                } else {
                    customerUserBody.set(req);
                    exchange.getResponseHeaders().add("Location",
                            "http://127.0.0.1:" + port + "/admin/realms/rafaga/users/kc-cust-1");
                }
                exchange.sendResponseHeaders(201, -1);
                exchange.close();
            } else if (path.endsWith("/role-mappings/realm")) {
                lastAssignedRoleBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                exchange.sendResponseHeaders(204, -1);
                exchange.close();
            } else {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        });
        server.createContext("/admin/realms/rafaga/roles/SUPER_ADMIN", exchange -> {
            byte[] body = "{\"id\":\"role-sa\",\"name\":\"SUPER_ADMIN\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/roles/CUSTOMER", exchange -> {
            byte[] body = "{\"id\":\"role-c\",\"name\":\"CUSTOMER\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter("http://127.0.0.1:" + port + "/realms/rafaga");

            IdentityProfile superAdmin = adapter.registerUser(
                    "tenant-tech",
                    new UserRegistration("platform-owner", "Platform", "Owner", "owner@rafaga.app", "Secret123!"),
                    UserRole.SUPER_ADMIN);
            assertThat(superAdmin.tenantId()).isNull();
            assertThat(superAdminUserBody.get()).doesNotContain("tenant_id").doesNotContain("tenant-tech");
            assertThat(lastAssignedRoleBody.get()).contains("SUPER_ADMIN");

            IdentityProfile defaultUser = adapter.registerUser(
                    "tenant-tech",
                    new UserRegistration("buyer", "Buyer", "One", "buyer@example.test", "Secret123!"),
                    null);
            assertThat(defaultUser.tenantId()).isEqualTo("tenant-tech");
            assertThat(customerUserBody.get()).contains("\"tenant_id\"").contains("\"tenant-tech\"");
            assertThat(lastAssignedRoleBody.get()).contains("CUSTOMER");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void listsUsersByRoleFromKeycloakWithTenantIdAttribute() throws Exception {
        AtomicReference<String> requestedQuery = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/roles/STORE_MANAGER/users", exchange -> {
            requestedQuery.set(exchange.getRequestURI().getQuery());
            byte[] body = """
                    [
                      {
                        "id": "kc-mgr-1",
                        "username": "ana.mgr",
                        "email": "ana@tienda.test",
                        "enabled": true,
                        "attributes": { "tenant_id": ["tenant-1"] }
                      },
                      {
                        "id": "kc-mgr-2",
                        "username": "luis.mgr",
                        "email": "luis@otra.test",
                        "enabled": false,
                        "attributes": { "tenant_id": ["tenant-2"] }
                      }
                    ]
                    """.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter("http://127.0.0.1:" + port + "/realms/rafaga");

            List<RoleUserSummary> managers = adapter.listUsersByRole(UserRole.STORE_MANAGER);

            assertThat(requestedQuery.get()).contains("briefRepresentation=false").contains("first=0").contains("max=100");
            assertThat(managers).hasSize(2);
            assertThat(managers.get(0)).isEqualTo(
                    new RoleUserSummary("kc-mgr-1", "ana.mgr", "ana@tienda.test", true, "tenant-1"));
            assertThat(managers.get(1)).isEqualTo(
                    new RoleUserSummary("kc-mgr-2", "luis.mgr", "luis@otra.test", false, "tenant-2"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void coversListUsersByRoleErrorEmptyAndAttributeEdgeCases() throws Exception {
        AtomicReference<String> mode = new AtomicReference<>("edge");

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/roles/STORE_MANAGER/users", exchange -> {
            switch (mode.get()) {
                case "empty" -> {
                    byte[] body = "[]".getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(body);
                    }
                }
                case "404" -> {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                }
                case "500" -> {
                    exchange.sendResponseHeaders(500, -1);
                    exchange.close();
                }
                case "400" -> {
                    exchange.sendResponseHeaders(400, -1);
                    exchange.close();
                }
                default -> {
                    byte[] body = """
                            [
                              null,
                              { "id": "", "username": "no-id", "enabled": true },
                              { "id": "kc-no-user", "username": "  ", "enabled": true },
                              { "id": "kc-scalar", "username": "scalar.mgr", "email": "s@test", "enabled": true, "attributes": { "tenant_id": "tenant-scalar" } },
                              { "id": "kc-blank-attr", "username": "blank.mgr", "enabled": false, "attributes": { "tenant_id": [" ", ""] } },
                              { "id": "kc-no-attr", "username": "noattr.mgr", "enabled": true }
                            ]
                            """.getBytes(StandardCharsets.UTF_8);
                    exchange.getResponseHeaders().add("Content-Type", "application/json");
                    exchange.sendResponseHeaders(200, body.length);
                    try (OutputStream os = exchange.getResponseBody()) {
                        os.write(body);
                    }
                }
            }
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter("http://127.0.0.1:" + port + "/realms/rafaga");

            List<RoleUserSummary> edgeUsers = adapter.listUsersByRole(UserRole.STORE_MANAGER);
            assertThat(edgeUsers).containsExactly(
                    new RoleUserSummary("kc-scalar", "scalar.mgr", "s@test", true, "tenant-scalar"),
                    new RoleUserSummary("kc-blank-attr", "blank.mgr", null, false, null),
                    new RoleUserSummary("kc-no-attr", "noattr.mgr", null, true, null));

            mode.set("empty");
            assertThat(adapter.listUsersByRole(UserRole.STORE_MANAGER)).isEmpty();

            mode.set("404");
            assertThat(adapter.listUsersByRole(UserRole.STORE_MANAGER)).isEmpty();

            mode.set("500");
            assertThatThrownBy(() -> adapter.listUsersByRole(UserRole.STORE_MANAGER))
                    .isInstanceOf(IdentityProviderUnavailableException.class);

            mode.set("400");
            assertThatThrownBy(() -> adapter.listUsersByRole(UserRole.STORE_MANAGER))
                    .isInstanceOf(IllegalStateException.class);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void supportsFullAdminRealmUriInAdminBaseUrl() throws Exception {
        AtomicReference<String> updatedBody = new AtomicReference<>();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        int port = server.getAddress().getPort();
        server.createContext("/realms/rafaga/protocol/openid-connect/token", exchange -> {
            byte[] body = "{\"access_token\":\"admin-token\",\"refresh_token\":\"\",\"token_type\":\"Bearer\",\"expires_in\":300}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
        });
        server.createContext("/admin/realms/rafaga/users/kc-42", exchange -> {
            updatedBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(204, -1);
            exchange.close();
        });
        server.start();
        try {
            KeycloakAdapter adapter = adapter(
                    "http://127.0.0.1:" + port + "/realms/rafaga",
                    "http://127.0.0.1:" + port + "/admin/realms/rafaga/");

            adapter.setUserEnabled("kc-42", true);
            assertThat(updatedBody.get()).contains("\"enabled\":true");
        } finally {
            server.stop(0);
        }
    }

    private KeycloakAdapter adapter(String issuer) {
        return adapter(issuer, null);
    }

    private KeycloakAdapter adapter(String issuer, String adminBaseUrl) {
        KeycloakProperties properties = new KeycloakProperties();
        properties.setIssuerUri(issuer);
        properties.setAdminBaseUrl(adminBaseUrl);
        properties.setClientId("rafaga-backend");
        properties.setClientSecret("client-secret");
        properties.setAdminClientId("rafaga-admin");
        properties.setAdminClientSecret("admin-secret");
        properties.setConnectTimeout(Duration.ofSeconds(2));
        properties.setReadTimeout(Duration.ofSeconds(2));
        RestClient restClient = new KeycloakClientConfiguration().keycloakRestClient(properties);
        @SuppressWarnings("unchecked")
        ObjectProvider<JwtDecoder> decoderProvider = mock(ObjectProvider.class);
        return new KeycloakAdapter(properties, decoderProvider, restClient);
    }
}
