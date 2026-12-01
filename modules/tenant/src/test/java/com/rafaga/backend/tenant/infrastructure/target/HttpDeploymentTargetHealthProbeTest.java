package com.rafaga.backend.tenant.infrastructure.target;

import static org.assertj.core.api.Assertions.assertThat;

import com.rafaga.backend.common.application.CorrelationIdPropagation;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class HttpDeploymentTargetHealthProbeTest {
    private HttpServer server;
    private String baseUrl;
    private final AtomicInteger statusCode = new AtomicInteger(200);
    private final AtomicReference<String> receivedCorrelationId = new AtomicReference<>();

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", exchange -> {
            receivedCorrelationId.set(exchange.getRequestHeaders().getFirst(CorrelationIdPropagation.HEADER));
            exchange.sendResponseHeaders(statusCode.get(), -1);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        MDC.clear();
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void returnsFalseForNullOrBlankInputs() {
        HttpDeploymentTargetHealthProbe probe = new HttpDeploymentTargetHealthProbe();
        assertThat(probe.isHealthy("http", null, "/actuator/health")).isFalse();
        assertThat(probe.isHealthy("http", "  ", "/actuator/health")).isFalse();
        assertThat(probe.isHealthy("http", baseUrl, null)).isFalse();
        assertThat(probe.isHealthy("http", baseUrl, "  ")).isFalse();
    }

    @Test
    void returnsTrueOn2xxAndNormalizesSlashesAndPropagatesCorrelationId() {
        HttpDeploymentTargetHealthProbe probe = new HttpDeploymentTargetHealthProbe();
        String correlationId = "123e4567-e89b-12d3-a456-426614174000";
        MDC.put(CorrelationIdPropagation.MDC_KEY, correlationId);

        assertThat(probe.isHealthy("http", baseUrl + "///", "actuator/health")).isTrue();
        assertThat(receivedCorrelationId.get()).isEqualTo(correlationId);
    }

    @Test
    void returnsFalseOnNon2xxOrUnreachableOrigin() {
        HttpDeploymentTargetHealthProbe probe = new HttpDeploymentTargetHealthProbe();
        statusCode.set(503);
        assertThat(probe.isHealthy("http", baseUrl, "/actuator/health")).isFalse();

        server.stop(0);
        assertThat(probe.isHealthy("http", baseUrl, "/actuator/health")).isFalse();
    }
}
