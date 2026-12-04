package com.rafaga.backend.identity.infrastructure.redis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

class RedisPasswordResetTokenStoreTest {

    @Test
    @SuppressWarnings("unchecked")
    void saveInvalidatesPreviousTokenAndStoresNewTokenWith15MinTtl() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.get(RedisPasswordResetTokenStore.USER_KEY_PREFIX + "kc-1")).thenReturn("old-hash");

        RedisPasswordResetTokenStore store = new RedisPasswordResetTokenStore(redis);
        Duration ttl = Duration.ofMinutes(15);
        store.save("kc-1", "new-hash", ttl);

        verify(redis).delete(RedisPasswordResetTokenStore.TOKEN_KEY_PREFIX + "old-hash");
        verify(ops).set(RedisPasswordResetTokenStore.TOKEN_KEY_PREFIX + "new-hash", "kc-1", ttl);
        verify(ops).set(RedisPasswordResetTokenStore.USER_KEY_PREFIX + "kc-1", "new-hash", ttl);
    }

    @Test
    @SuppressWarnings("unchecked")
    void consumeAtomicallyDeletesTokenAndUserIndex() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        when(ops.getAndDelete(RedisPasswordResetTokenStore.TOKEN_KEY_PREFIX + "hash-1")).thenReturn("kc-1");
        when(ops.get(RedisPasswordResetTokenStore.USER_KEY_PREFIX + "kc-1")).thenReturn("hash-1");

        RedisPasswordResetTokenStore store = new RedisPasswordResetTokenStore(redis);
        assertThat(store.consumeKeycloakId("hash-1")).contains("kc-1");
        verify(redis).delete(RedisPasswordResetTokenStore.USER_KEY_PREFIX + "kc-1");
    }
}
