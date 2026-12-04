package com.rafaga.backend.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class RateLimitRulePasswordResetTest {

    @Test
    void matchesForgotAndResetPasswordEndpointsWithConfiguredLimits() {
        RateLimitProperties props = new RateLimitProperties();
        props.setForgotPasswordPerWindow(4);
        props.setResetPasswordPerWindow(6);

        MockHttpServletRequest forgot = new MockHttpServletRequest("POST", "/api/public/auth/forgot-password");
        forgot.setRemoteAddr("10.0.0.1");
        RateLimitRule forgotRule = RateLimitRule.forRequest(forgot).orElseThrow();
        assertThat(forgotRule).isEqualTo(RateLimitRule.FORGOT_PASSWORD);
        assertThat(forgotRule.limit(props)).isEqualTo(4);
        assertThat(forgotRule.clientKey(forgot)).isEqualTo("ip:10.0.0.1");

        MockHttpServletRequest reset = new MockHttpServletRequest("POST", "/api/public/auth/reset-password");
        reset.setRemoteAddr("10.0.0.2");
        RateLimitRule resetRule = RateLimitRule.forRequest(reset).orElseThrow();
        assertThat(resetRule).isEqualTo(RateLimitRule.RESET_PASSWORD);
        assertThat(resetRule.limit(props)).isEqualTo(6);
        assertThat(resetRule.clientKey(reset)).isEqualTo("ip:10.0.0.2");
    }
}
