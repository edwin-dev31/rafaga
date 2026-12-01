package com.rafaga.backend.tenant.infrastructure.cloudflare;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.tenant.application.port.CloudflareHostnamePort;
import com.rafaga.backend.tenant.application.port.CloudflareProvisioningException;
import com.rafaga.backend.tenant.application.port.CustomHostnameStatus;
import com.rafaga.backend.tenant.application.port.R2CorsPort;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CloudflareAdaptersTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger statusCode = new AtomicInteger(200);
    private final AtomicReference<String> responseBody = new AtomicReference<>("{}");
    private final AtomicInteger lookupStatusCode = new AtomicInteger(200);
    private final AtomicReference<String> lookupBody = new AtomicReference<>("{\"success\":true,\"result\":[]}");
    private final AtomicReference<String> lastMethod = new AtomicReference<>();
    private final AtomicReference<String> lastPath = new AtomicReference<>();
    private final AtomicReference<String> lastAuthHeader = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handleRequest);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handleRequest(HttpExchange exchange) throws IOException {
        lastMethod.set(exchange.getRequestMethod());
        lastPath.set(exchange.getRequestURI().toString());
        lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));

        boolean isLookup = "GET".equals(exchange.getRequestMethod())
                && exchange.getRequestURI().getQuery() != null
                && exchange.getRequestURI().getQuery().contains("hostname=");
        int code = isLookup ? lookupStatusCode.get() : statusCode.get();
        String body = isLookup ? lookupBody.get() : responseBody.get();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    private CloudflareProperties validProperties() {
        CloudflareProperties props = new CloudflareProperties();
        props.setEnabled(true);
        props.setApiBaseUrl(baseUrl);
        props.setZoneId(" zone-123 ");
        props.setApiToken("secret-token");
        props.setAccountId(" acc-456 ");
        props.setR2Bucket(" rafaga-media ");
        props.setConnectTimeout(Duration.ofSeconds(1));
        props.setReadTimeout(Duration.ofSeconds(2));
        return props;
    }

    @Test
    void cloudflarePropertiesGettersAndSettersWork() {
        CloudflareProperties props = validProperties();
        assertThat(props.isEnabled()).isTrue();
        assertThat(props.getApiBaseUrl()).isEqualTo(baseUrl);
        assertThat(props.getZoneId()).isEqualTo(" zone-123 ");
        assertThat(props.getApiToken()).isEqualTo("secret-token");
        assertThat(props.getAccountId()).isEqualTo(" acc-456 ");
        assertThat(props.getR2Bucket()).isEqualTo(" rafaga-media ");
        assertThat(props.getConnectTimeout()).isEqualTo(Duration.ofSeconds(1));
        assertThat(props.getReadTimeout()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void customHostnameAdapterRejectsMissingConfig() {
        CloudflareProperties missingZone = validProperties();
        missingZone.setZoneId("  ");
        assertThatThrownBy(() -> new CloudflareCustomHostnameAdapter(missingZone))
                .isInstanceOf(IllegalStateException.class);

        CloudflareProperties nullZone = validProperties();
        nullZone.setZoneId(null);
        assertThatThrownBy(() -> new CloudflareCustomHostnameAdapter(nullZone))
                .isInstanceOf(IllegalStateException.class);

        CloudflareProperties missingToken = validProperties();
        missingToken.setApiToken("");
        assertThatThrownBy(() -> new CloudflareCustomHostnameAdapter(missingToken))
                .isInstanceOf(IllegalStateException.class);

        CloudflareProperties nullToken = validProperties();
        nullToken.setApiToken(null);
        assertThatThrownBy(() -> new CloudflareCustomHostnameAdapter(nullToken))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void createOrGetCustomHostnameReturnsActiveStatus() {
        responseBody.set("""
                {
                  "success": true,
                  "result": {
                    "id": "ch-1",
                    "hostname": "shop.acme.com",
                    "status": "active",
                    "ssl": { "status": "active" },
                    "ownership_verification": { "name": "_cf.shop.acme.com", "value": "tok-1" }
                  }
                }
                """);
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        CustomHostnameStatus status = adapter.createOrGetCustomHostname("shop.acme.com");

        assertThat(lastMethod.get()).isEqualTo("POST");
        assertThat(lastPath.get()).isEqualTo("/zones/zone-123/custom_hostnames");
        assertThat(lastAuthHeader.get()).isEqualTo("Bearer secret-token");
        assertThat(status.externalId()).isEqualTo("ch-1");
        assertThat(status.hostname()).isEqualTo("shop.acme.com");
        assertThat(status.ownershipVerified()).isTrue();
        assertThat(status.certificateReady()).isTrue();
        assertThat(status.failed()).isFalse();
        assertThat(status.failureCode()).isNull();
        assertThat(status.verificationRecordName()).isEqualTo("_cf.shop.acme.com");
        assertThat(status.verificationRecordValue()).isEqualTo("tok-1");
    }

    @Test
    void createOrGetCustomHostnameHandlesFailedStatuses() {
        responseBody.set("""
                {
                  "success": true,
                  "result": {
                    "id": "ch-2",
                    "hostname": "bad.acme.com",
                    "status": "blocked",
                    "ssl": { "status": "" }
                  }
                }
                """);
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        CustomHostnameStatus blocked = adapter.createOrGetCustomHostname("bad.acme.com");
        assertThat(blocked.failed()).isTrue();
        assertThat(blocked.failureCode()).isEqualTo("CLOUDFLARE_STATUS_BLOCKED");

        responseBody.set("""
                {
                  "success": true,
                  "result": {
                    "id": "ch-3",
                    "hostname": "exp.acme.com",
                    "status": "pending",
                    "ssl": { "status": "expired" }
                  }
                }
                """);
        CustomHostnameStatus expired = adapter.createOrGetCustomHostname("exp.acme.com");
        assertThat(expired.failed()).isTrue();
        assertThat(expired.failureCode()).isEqualTo("CLOUDFLARE_STATUS_EXPIRED");
    }

    @Test
    void createOrGetCustomHostnameResolves409ConflictAndThrowsWhenMissing() {
        statusCode.set(409);
        lookupBody.set("""
                {
                  "success": true,
                  "result": [
                    {
                      "id": "ch-existing",
                      "hostname": "shop.acme.com",
                      "status": "pending",
                      "ssl": { "status": "pending_validation" }
                    }
                  ]
                }
                """);
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        CustomHostnameStatus resolved = adapter.createOrGetCustomHostname("shop.acme.com");
        assertThat(resolved.externalId()).isEqualTo("ch-existing");
        assertThat(resolved.ownershipVerified()).isFalse();

        lookupBody.set("{\"success\":true,\"result\":[]}");
        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("CLOUDFLARE_CONFLICT_NOT_FOUND");
                    assertThat(cpe.retryable()).isTrue();
                });
    }

    @Test
    void createOrGetCustomHostnameTranslatesErrors() {
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        responseBody.set("{\"success\":false}");
        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_CREATE_FAILED"));

        statusCode.set(400);
        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("CLOUDFLARE_CREATE_HTTP_400");
                    assertThat(cpe.retryable()).isFalse();
                });

        statusCode.set(429);
        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).retryable()).isTrue());

        statusCode.set(503);
        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).retryable()).isTrue());
    }

    @Test
    void getCustomHostnameHandlesByIdBlankId404AndErrors() {
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        responseBody.set("""
                {
                  "success": true,
                  "result": { "id": "ch-10", "hostname": "shop.acme.com", "status": "active", "ssl": { "status": "active" } }
                }
                """);
        Optional<CustomHostnameStatus> found = adapter.getCustomHostname("ch-10", "shop.acme.com");
        assertThat(found).isPresent();
        assertThat(found.get().externalId()).isEqualTo("ch-10");

        lookupBody.set("""
                {
                  "success": true,
                  "result": [{ "id": "ch-11", "hostname": "shop.acme.com", "status": "active", "ssl": { "status": "active" } }]
                }
                """);
        assertThat(adapter.getCustomHostname(null, "shop.acme.com")).isPresent();
        assertThat(adapter.getCustomHostname("  ", "shop.acme.com")).isPresent();

        statusCode.set(404);
        assertThat(adapter.getCustomHostname("ch-missing", "shop.acme.com")).isEmpty();

        statusCode.set(500);
        assertThatThrownBy(() -> adapter.getCustomHostname("ch-10", "shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_GET_HTTP_500"));

        lookupStatusCode.set(408);
        assertThatThrownBy(() -> adapter.getCustomHostname("", "shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("CLOUDFLARE_LOOKUP_HTTP_408");
                    assertThat(cpe.retryable()).isTrue();
                });
    }

    @Test
    void deleteCustomHostnameHandlesSuccessBlank404AndError() {
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(validProperties());

        adapter.deleteCustomHostname(null);
        adapter.deleteCustomHostname(" ");
        assertThat(lastMethod.get()).isNull();

        statusCode.set(200);
        adapter.deleteCustomHostname("ch-99");
        assertThat(lastMethod.get()).isEqualTo("DELETE");
        assertThat(lastPath.get()).isEqualTo("/zones/zone-123/custom_hostnames/ch-99");

        statusCode.set(404);
        adapter.deleteCustomHostname("ch-missing");

        statusCode.set(502);
        assertThatThrownBy(() -> adapter.deleteCustomHostname("ch-err"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_DELETE_HTTP_502"));
    }

    @Test
    void customHostnameAdapterHandlesNetworkErrors() {
        CloudflareProperties props = validProperties();
        server.stop(0);
        CloudflareCustomHostnameAdapter adapter = new CloudflareCustomHostnameAdapter(props);

        assertThatThrownBy(() -> adapter.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_NETWORK_ERROR"));

        assertThatThrownBy(() -> adapter.getCustomHostname("ch-1", "shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_NETWORK_ERROR"));

        assertThatThrownBy(() -> adapter.getCustomHostname("", "shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_NETWORK_ERROR"));

        assertThatThrownBy(() -> adapter.deleteCustomHostname("ch-1"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).failureCode())
                        .isEqualTo("CLOUDFLARE_NETWORK_ERROR"));
    }

    @Test
    void r2CorsAdapterValidatesConfigAppliesCorsAndTranslatesErrors() {
        CloudflareProperties missingAccount = validProperties();
        missingAccount.setAccountId(" ");
        assertThatThrownBy(() -> new CloudflareR2CorsAdapter(missingAccount))
                .isInstanceOf(IllegalStateException.class);

        CloudflareProperties missingBucket = validProperties();
        missingBucket.setR2Bucket("");
        assertThatThrownBy(() -> new CloudflareR2CorsAdapter(missingBucket))
                .isInstanceOf(IllegalStateException.class);

        CloudflareProperties missingToken = validProperties();
        missingToken.setApiToken(null);
        assertThatThrownBy(() -> new CloudflareR2CorsAdapter(missingToken))
                .isInstanceOf(IllegalStateException.class);

        CloudflareR2CorsAdapter adapter = new CloudflareR2CorsAdapter(validProperties());
        statusCode.set(200);
        adapter.applyAllowedOrigins(List.of("https://shop.acme.com"));
        assertThat(lastMethod.get()).isEqualTo("PUT");
        assertThat(lastPath.get()).isEqualTo("/accounts/acc-456/r2/buckets/rafaga-media/cors");

        statusCode.set(403);
        assertThatThrownBy(() -> adapter.applyAllowedOrigins(List.of("https://shop.acme.com")))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("R2_CORS_HTTP_403");
                    assertThat(cpe.retryable()).isFalse();
                });

        statusCode.set(429);
        assertThatThrownBy(() -> adapter.applyAllowedOrigins(List.of("https://shop.acme.com")))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).retryable()).isTrue());

        statusCode.set(500);
        assertThatThrownBy(() -> adapter.applyAllowedOrigins(List.of("https://shop.acme.com")))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> assertThat(((CloudflareProvisioningException) ex).retryable()).isTrue());

        server.stop(0);
        assertThatThrownBy(() -> adapter.applyAllowedOrigins(List.of("https://shop.acme.com")))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("R2_CORS_NETWORK_ERROR");
                    assertThat(cpe.retryable()).isTrue();
                    assertThat(cpe.getCause()).isNotNull();
                });
    }

    @Test
    void disabledCloudflareAdaptersFailClosed() {
        DisabledCloudflareAdapters config = new DisabledCloudflareAdapters();
        CloudflareHostnamePort hostnamePort = config.disabledCloudflareHostnamePort();
        R2CorsPort corsPort = config.disabledR2CorsPort();

        assertThatThrownBy(() -> hostnamePort.createOrGetCustomHostname("shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class)
                .satisfies(ex -> {
                    CloudflareProvisioningException cpe = (CloudflareProvisioningException) ex;
                    assertThat(cpe.failureCode()).isEqualTo("CLOUDFLARE_DISABLED");
                    assertThat(cpe.retryable()).isFalse();
                });
        assertThatThrownBy(() -> hostnamePort.getCustomHostname("id", "shop.acme.com"))
                .isInstanceOf(CloudflareProvisioningException.class);
        assertThatThrownBy(() -> hostnamePort.deleteCustomHostname("id"))
                .isInstanceOf(CloudflareProvisioningException.class);
        assertThatThrownBy(() -> corsPort.applyAllowedOrigins(List.of("https://shop.acme.com")))
                .isInstanceOf(CloudflareProvisioningException.class);
    }
}
