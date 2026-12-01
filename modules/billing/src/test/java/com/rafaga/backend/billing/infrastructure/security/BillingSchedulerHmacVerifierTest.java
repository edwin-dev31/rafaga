package com.rafaga.backend.billing.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class BillingSchedulerHmacVerifierTest {

    private static final Instant NOW = Instant.parse("2026-12-01T13:00:00Z");
    private static final String SECRET = "super-secret-scheduler-hmac-key";

    @Test
    void acceptsValidHmacWithinClockSkewWindow() {
        BillingSchedulerHmacVerifier verifier = createVerifier();
        String ts = String.valueOf(NOW.getEpochSecond() - 60);
        String body = "{\"trigger\":\"cron\"}";
        String sig = BillingSchedulerHmacVerifier.computeHmacHex(SECRET, ts + "." + body);

        assertThatCode(() -> verifier.verify(ts, sig, body)).doesNotThrowAnyException();
    }

    @Test
    void rejectsInvalidSignatureAndExpiredTimestamp() {
        BillingSchedulerHmacVerifier verifier = createVerifier();
        String validTs = String.valueOf(NOW.getEpochSecond());

        assertThatThrownBy(() -> verifier.verify(validTs, "deadbeef", "{}"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_SCHEDULER_UNAUTHORIZED);

        String expiredTs = String.valueOf(NOW.getEpochSecond() - 301);
        String sigForExpired = BillingSchedulerHmacVerifier.computeHmacHex(SECRET, expiredTs + ".{}");

        assertThatThrownBy(() -> verifier.verify(expiredTs, sigForExpired, "{}"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_SCHEDULER_UNAUTHORIZED);
    }

    @Test
    void rejectsMissingHeaders() {
        BillingSchedulerHmacVerifier verifier = createVerifier();

        assertThatThrownBy(() -> verifier.verify(null, null, "{}"))
                .isInstanceOf(BillingException.class)
                .extracting(ex -> ((BillingException) ex).getErrorCode())
                .isEqualTo(BillingErrorCode.BILLING_SCHEDULER_UNAUTHORIZED);
    }

    private static BillingSchedulerHmacVerifier createVerifier() {
        BillingProperties props = new BillingProperties();
        props.getScheduler().setHmacSecret(SECRET);
        props.getScheduler().setMaxClockSkewSeconds(300L);
        BillingDateCalculator calculator = new BillingDateCalculator(Clock.fixed(NOW, ZoneOffset.UTC));
        return new BillingSchedulerHmacVerifier(props, calculator);
    }
}
