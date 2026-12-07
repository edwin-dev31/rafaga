package com.rafaga.backend.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

class ProductionRedisConfigurationTest {
    @Test
    void productionYamlDoesNotDefineEmptyRedisClusterBlockForStandaloneDeployments() throws Exception {
        YamlPropertySourceLoader loader = new YamlPropertySourceLoader();
        List<PropertySource<?>> sources = loader.load(
                "application-production",
                new ClassPathResource("application-production.yaml"));

        assertThat(sources).isNotEmpty();
        PropertySource<?> source = sources.getFirst();
        assertThat(source.containsProperty("spring.data.redis.host")).isTrue();
        assertThat(source.containsProperty("spring.data.redis.cluster.nodes")).isFalse();
        assertThat(source.containsProperty("spring.data.redis.cluster.max-redirects")).isFalse();
        assertThat(source.getProperty("server.forward-headers-strategy")).isEqualTo("none");
        assertThat(source.containsProperty("rafaga.rate-limit.token-refresh-per-window")).isTrue();
        assertThat(source.containsProperty("rafaga.rate-limit.logout-per-window")).isTrue();
        assertThat(source.containsProperty("rafaga.rate-limit.password-change-per-window")).isTrue();
        assertThat(source.containsProperty("rafaga.rate-limit.forgot-password-per-window")).isTrue();
        assertThat(source.containsProperty("rafaga.rate-limit.reset-password-per-window")).isTrue();
    }
}
