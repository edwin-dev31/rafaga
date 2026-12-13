package com.rafaga.backend.identity.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class ProductionAuthCookieValidatorTest {
    @Test
    void allowsStartupWhenRefreshCookieIsSecure() {
        AuthCookieProperties properties = new AuthCookieProperties();
        properties.setSecure(true);

        assertThatCode(() -> new ProductionAuthCookieValidator(properties))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsStartupWhenRefreshCookieIsNotSecureInProduction() {
        AuthCookieProperties properties = new AuthCookieProperties();
        properties.setSecure(false);

        assertThatThrownBy(() -> new ProductionAuthCookieValidator(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("rafaga.auth.cookie.secure must be true");
    }
}
