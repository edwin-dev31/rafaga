package com.rafaga.backend.common.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.common.application.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CommonUtilitiesTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void sanitizesNullAndControlCharactersForLogs() {
        assertThat(LogSanitizer.sanitize(null)).isEqualTo("null");
        assertThat(LogSanitizer.sanitize("tenant-1")).isEqualTo("tenant-1");
        assertThat(LogSanitizer.sanitize("a\rb\nc\r\nd")).isEqualTo("a_b_c__d");
    }

    @Test
    void runsAndCallsWithinTenantContextAndRestoresPreviousState() {
        assertThat(TenantContext.isSet()).isFalse();

        String result = TenantContext.callAs("tenant-a", () -> {
            assertThat(TenantContext.getCurrentTenantId()).isEqualTo("tenant-a");
            TenantContext.runAs("tenant-b", () -> assertThat(TenantContext.getCurrentTenantId()).isEqualTo("tenant-b"));
            assertThat(TenantContext.getCurrentTenantId()).isEqualTo("tenant-a");
            return "ok";
        });

        assertThat(result).isEqualTo("ok");
        assertThat(TenantContext.isSet()).isFalse();
    }

    @Test
    void restoresPreviousTenantContextEvenWhenActionThrows() {
        TenantContext.setCurrentTenantId("outer-tenant");

        assertThatThrownBy(() -> TenantContext.runAs("inner-tenant", () -> {
            assertThat(TenantContext.getCurrentTenantId()).isEqualTo("inner-tenant");
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class);

        assertThat(TenantContext.getCurrentTenantId()).isEqualTo("outer-tenant");
    }
}
