package com.rafaga.backend.identity.application.port;

import java.time.Duration;
import java.util.Optional;

public interface PasswordResetTokenStore {
    void save(String keycloakId, String tokenHash, Duration ttl);

    Optional<String> consumeKeycloakId(String tokenHash);
}
