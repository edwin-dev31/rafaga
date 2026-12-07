package com.rafaga.backend.tenant.application.service.directory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class DomainAddressValidatorTest {

    @Test
    void normalizesValidDomains() {
        assertThat(DomainAddressValidator.normalizeDomain("  Shop.Example.COM  ")).isEqualTo("shop.example.com");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "https://shop.com", "shop.com/path", "*.shop.com", "my shop.com"})
    void rejectsInvalidDomains(String rawDomain) {
        assertThatThrownBy(() -> DomainAddressValidator.normalizeDomain(rawDomain))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void acceptsValidHttpsOrigins() {
        DomainAddressValidator.validateHttpsOrigin("https://shop-origin.rafaga.app");
        DomainAddressValidator.validateHttpsOrigin("https://shop-origin.rafaga.app:8443");
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "   ",
            "https://*.rafaga.app",
            "not a valid uri",
            "http://shop.rafaga.app",
            "https:///missing-host",
            "https://user:pass@shop.rafaga.app",
            "https://shop.rafaga.app/path",
            "https://shop.rafaga.app?a=1",
            "https://shop.rafaga.app#frag"
    })
    void rejectsInvalidHttpsOrigins(String origin) {
        assertThatThrownBy(() -> DomainAddressValidator.validateHttpsOrigin(origin))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
