package com.rafaga.backend.identity.infrastructure.config;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Fail-fast startup guard ensuring refresh-token cookies always carry the Secure
 * attribute when running with the production Spring profile (W-02).
 */
@Component
@Profile("production")
public class ProductionAuthCookieValidator {
    public ProductionAuthCookieValidator(AuthCookieProperties properties) {
        if (!properties.isSecure()) {
            throw new IllegalStateException(
                    "rafaga.auth.cookie.secure must be true when the production profile is active");
        }
    }
}
