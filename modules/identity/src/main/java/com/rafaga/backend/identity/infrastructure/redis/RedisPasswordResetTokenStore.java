package com.rafaga.backend.identity.infrastructure.redis;

import com.rafaga.backend.identity.application.port.PasswordResetTokenStore;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Stores password reset token hashes in Redis with a 15-minute TTL and atomic one-time consumption.
 */
@Component
public class RedisPasswordResetTokenStore implements PasswordResetTokenStore {
    static final String TOKEN_KEY_PREFIX = "auth:password-reset:token:";
    static final String USER_KEY_PREFIX = "auth:password-reset:user:";

    private final StringRedisTemplate redisTemplate;

    public RedisPasswordResetTokenStore(StringRedisTemplate redisTemplate) {
        this.redisTemplate = Objects.requireNonNull(redisTemplate, "redisTemplate must not be null");
    }

    @Override
    public void save(String keycloakId, String tokenHash, Duration ttl) {
        Objects.requireNonNull(keycloakId, "keycloakId must not be null");
        Objects.requireNonNull(tokenHash, "tokenHash must not be null");
        Objects.requireNonNull(ttl, "ttl must not be null");

        String userKey = USER_KEY_PREFIX + keycloakId;
        String previousTokenHash = redisTemplate.opsForValue().get(userKey);
        if (previousTokenHash != null && !previousTokenHash.isBlank()) {
            redisTemplate.delete(TOKEN_KEY_PREFIX + previousTokenHash);
        }

        redisTemplate.opsForValue().set(TOKEN_KEY_PREFIX + tokenHash, keycloakId, ttl);
        redisTemplate.opsForValue().set(userKey, tokenHash, ttl);
    }

    @Override
    public Optional<String> consumeKeycloakId(String tokenHash) {
        if (tokenHash == null || tokenHash.isBlank()) {
            return Optional.empty();
        }
        String keycloakId = redisTemplate.opsForValue().getAndDelete(TOKEN_KEY_PREFIX + tokenHash);
        if (keycloakId == null || keycloakId.isBlank()) {
            return Optional.empty();
        }
        String userKey = USER_KEY_PREFIX + keycloakId;
        String currentHash = redisTemplate.opsForValue().get(userKey);
        if (tokenHash.equals(currentHash)) {
            redisTemplate.delete(userKey);
        }
        return Optional.of(keycloakId);
    }
}
