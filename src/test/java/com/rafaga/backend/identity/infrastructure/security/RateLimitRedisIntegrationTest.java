package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Verifies RateLimitService Lua atomicity, concurrency, TTL repair, and real
 * Retry-After calculation against a real Redis container.
 */
@Testcontainers
class RateLimitRedisIntegrationTest {
    @Container
    private static final GenericContainer<?> REDIS = new GenericContainer<>("redis:8-alpine")
            .withExposedPorts(6379);

    private static LettuceConnectionFactory connectionFactory;
    private static StringRedisTemplate redisTemplate;

    @BeforeAll
    static void startRedisTemplate() {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(
                REDIS.getHost(), REDIS.getMappedPort(6379));
        configuration.setDatabase(14);
        LettuceClientConfiguration clientConfiguration = LettuceClientConfiguration.builder()
                .commandTimeout(Duration.ofSeconds(10))
                .build();
        connectionFactory = new LettuceConnectionFactory(configuration, clientConfiguration);
        connectionFactory.afterPropertiesSet();
        redisTemplate = new StringRedisTemplate(connectionFactory);
        redisTemplate.afterPropertiesSet();
    }

    @AfterAll
    static void stopRedisTemplate() {
        if (connectionFactory != null) {
            connectionFactory.destroy();
        }
    }

    @BeforeEach
    void verifyRedisAvailable() {
        try (var connection = connectionFactory.getConnection()) {
            assertThat(connection.ping()).isEqualTo("PONG");
        }
    }

    @Test
    void enforcesExactLimitUnderConcurrentRedisIncrements() throws Exception {
        RateLimitProperties properties = properties(5, Duration.ofSeconds(30));
        RateLimitService service = new RateLimitService(properties, providerOf(redisTemplate));
        String clientIp = "ip:203.0.113." + UUID.randomUUID();

        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Void>> tasks = IntStream.range(0, 24)
                    .<Callable<Void>>mapToObj(i -> () -> {
                        RateLimitService.RateLimitDecision decision =
                                service.check(RateLimitRule.LOGIN, "global", clientIp);
                        if (decision.allowed()) {
                            allowed.incrementAndGet();
                        } else {
                            rejected.incrementAndGet();
                        }
                        return null;
                    })
                    .toList();
            for (Future<Void> future : pool.invokeAll(tasks)) {
                future.get();
            }
        }

        assertThat(allowed.get()).isEqualTo(5);
        assertThat(rejected.get()).isEqualTo(19);
    }

    @Test
    void repairsOrphanedRedisKeyWithoutTtlAndSetsExpiration() throws Exception {
        RateLimitProperties properties = properties(3, Duration.ofSeconds(20));
        RateLimitService service = new RateLimitService(properties, providerOf(redisTemplate));
        String clientIdentity = "ip:198.51.100." + UUID.randomUUID();
        String redisKey = expectedRedisKey(RateLimitRule.LOGIN, "global", clientIdentity);

        // Seed an orphaned counter without TTL (PTTL == -1)
        redisTemplate.opsForValue().set(redisKey, "3");
        assertThat(redisTemplate.getExpire(redisKey)).isEqualTo(-1L);

        RateLimitService.RateLimitDecision decision =
                service.check(RateLimitRule.LOGIN, "global", clientIdentity);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isBetween(1L, 20L);
        assertThat(redisTemplate.getExpire(redisKey)).isGreaterThan(0L);
    }

    @Test
    void returnsRealRemainingTtlInRetryAfterAndAllowsAfterWindowExpires() throws Exception {
        RateLimitProperties properties = properties(1, Duration.ofSeconds(3));
        RateLimitService service = new RateLimitService(properties, providerOf(redisTemplate));
        String clientIdentity = "ip:192.0.2." + UUID.randomUUID();

        assertThat(service.check(RateLimitRule.LOGIN, "global", clientIdentity).allowed()).isTrue();

        Thread.sleep(1_300L);
        RateLimitService.RateLimitDecision rejected =
                service.check(RateLimitRule.LOGIN, "global", clientIdentity);
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isBetween(1L, 2L);

        Thread.sleep(2_000L);
        assertThat(service.check(RateLimitRule.LOGIN, "global", clientIdentity).allowed()).isTrue();
    }

    private RateLimitProperties properties(int loginLimit, Duration window) {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setWindow(window);
        properties.setLoginPerWindow(loginLimit);
        return properties;
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<StringRedisTemplate> providerOf(StringRedisTemplate template) {
        ObjectProvider<StringRedisTemplate> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(template);
        return provider;
    }

    private String expectedRedisKey(RateLimitRule rule, String scopeKey, String clientIdentity) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest((scopeKey + ":" + clientIdentity).getBytes(StandardCharsets.UTF_8));
        return "rafaga:rate-limit:" + rule.nameValue() + ":" + HexFormat.of().formatHex(digest);
    }
}
