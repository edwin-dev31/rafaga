package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

class RateLimitServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void handlesConcurrentRedisIncrementsAtomicallyUpToConfiguredLimit() throws Exception {
        RateLimitProperties properties = propertiesWithLimit(5, Duration.ofSeconds(60));
        FakeLuaRedisStore store = new FakeLuaRedisStore();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(1);
            long windowMillis = Long.parseLong(invocation.getArgument(2));
            return store.evalIncrementAndExpire(keys.getFirst(), windowMillis);
        });

        RateLimitService service = new RateLimitService(
                properties,
                providerOf(redis),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        int totalRequests = 20;
        AtomicInteger allowed = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();

        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            List<Callable<Void>> tasks = java.util.stream.IntStream.range(0, totalRequests)
                    .<Callable<Void>>mapToObj(i -> () -> {
                        RateLimitService.RateLimitDecision decision =
                                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.50");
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
        assertThat(rejected.get()).isEqualTo(15);
    }

    @Test
    @SuppressWarnings("unchecked")
    void repairsExistingRedisKeyWithoutTtlViaLuaScript() {
        assertThat(RateLimitService.INCREMENT_AND_EXPIRE_LUA)
                .contains("INCR")
                .contains("PTTL")
                .contains("ttl == -1")
                .contains("PEXPIRE");

        RateLimitProperties properties = propertiesWithLimit(3, Duration.ofSeconds(60));
        FakeLuaRedisStore store = new FakeLuaRedisStore();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString())).thenAnswer(invocation -> {
            List<String> keys = invocation.getArgument(1);
            long windowMillis = Long.parseLong(invocation.getArgument(2));
            // Simulate a pre-existing orphaned key with count=3 and TTL=-1 (no expiration)
            store.seedWithoutTtl(keys.getFirst(), 3L);
            return store.evalIncrementAndExpire(keys.getFirst(), windowMillis);
        });

        RateLimitService service = new RateLimitService(properties, providerOf(redis));
        RateLimitService.RateLimitDecision decision =
                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.51");

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.retryAfterSeconds()).isEqualTo(60L);
        assertThat(store.allEntriesHavePositiveTtl()).isTrue();
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsRetryAfterRoundedUpFromActualRedisRemainingTtl() {
        RateLimitProperties properties = propertiesWithLimit(1, Duration.ofSeconds(60));
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenReturn(List.of(2L, 1_250L))
                .thenReturn(List.of(3L, 100L));

        RateLimitService service = new RateLimitService(properties, providerOf(redis));

        RateLimitService.RateLimitDecision firstRejected =
                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.52");
        RateLimitService.RateLimitDecision secondRejected =
                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.52");

        assertThat(firstRejected.allowed()).isFalse();
        assertThat(firstRejected.retryAfterSeconds()).isEqualTo(2L);
        assertThat(secondRejected.allowed()).isFalse();
        assertThat(secondRejected.retryAfterSeconds()).isEqualTo(1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void fallsBackToStricterLocalWindowWhenRedisFails() {
        RateLimitProperties properties = propertiesWithLimit(4, Duration.ofSeconds(60));
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenThrow(new QueryTimeoutException("Redis down"));

        RateLimitService service = new RateLimitService(
                properties,
                providerOf(redis),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        // Stricter fallback halves configured limit: 4 / 2 = 2
        assertThat(service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.53").allowed()).isTrue();
        assertThat(service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.53").allowed()).isTrue();
        RateLimitService.RateLimitDecision rejected =
                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.53");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(60L);
    }

    @Test
    void rejectsInvalidRateLimitPropertiesOnValidation() {
        RateLimitProperties invalidWindow = new RateLimitProperties();
        invalidWindow.setWindow(Duration.ZERO);
        assertThatThrownBy(invalidWindow::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("window");

        RateLimitProperties invalidLimit = new RateLimitProperties();
        invalidLimit.setLoginPerWindow(0);
        assertThatThrownBy(invalidLimit::validate)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("login-per-window");
    }

    @Test
    @SuppressWarnings("unchecked")
    void handlesDisabledFlagMalformedRedisReplyAndNonPositiveTtl() {
        RateLimitProperties disabled = propertiesWithLimit(1, Duration.ofSeconds(60));
        disabled.setEnabled(false);
        RateLimitService disabledService = new RateLimitService(disabled, providerOf(null));
        assertThat(disabledService.check(RateLimitRule.LOGIN, "global", "ip:1.1.1.1").allowed()).isTrue();

        RateLimitProperties properties = propertiesWithLimit(2, Duration.ofSeconds(60));
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(RedisScript.class), anyList(), anyString()))
                .thenReturn(null)
                .thenReturn(List.of("bad"))
                .thenReturn(List.of(3L, -1L));

        RateLimitService service = new RateLimitService(
                properties,
                providerOf(redis),
                Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC));

        // Null and malformed replies fall back to local stricter limit (2 / 2 = 1)
        assertThat(service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.80").allowed()).isTrue();
        assertThat(service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.80").allowed()).isFalse();

        // Non-positive TTL from Redis falls back to configured window (60s)
        RateLimitService.RateLimitDecision nonPositiveTtl =
                service.check(RateLimitRule.LOGIN, "global", "ip:203.0.113.81");
        assertThat(nonPositiveTtl.allowed()).isFalse();
        assertThat(nonPositiveTtl.retryAfterSeconds()).isEqualTo(60L);
    }

    private RateLimitProperties propertiesWithLimit(int loginLimit, Duration window) {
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

    /** Thread-safe in-memory equivalent of the atomic Redis Lua script for unit verification. */
    private static final class FakeLuaRedisStore {
        private final Map<String, Entry> entries = new ConcurrentHashMap<>();

        synchronized void seedWithoutTtl(String key, long count) {
            entries.putIfAbsent(key, new Entry(count, -1L));
        }

        synchronized List<Long> evalIncrementAndExpire(String key, long windowMillis) {
            Entry current = entries.get(key);
            long count = current == null ? 1L : current.count() + 1L;
            long ttl = current == null ? -1L : current.ttlMillis();
            if (count == 1L || ttl == -1L) {
                ttl = windowMillis;
            }
            entries.put(key, new Entry(count, ttl));
            return List.of(count, ttl);
        }

        synchronized boolean allEntriesHavePositiveTtl() {
            return !entries.isEmpty() && entries.values().stream().allMatch(entry -> entry.ttlMillis() > 0);
        }

        private record Entry(long count, long ttlMillis) {
        }
    }
}
