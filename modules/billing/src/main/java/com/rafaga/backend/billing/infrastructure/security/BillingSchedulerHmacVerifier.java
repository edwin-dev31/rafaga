package com.rafaga.backend.billing.infrastructure.security;

import com.rafaga.backend.billing.domain.exception.BillingErrorCode;
import com.rafaga.backend.billing.domain.exception.BillingException;
import com.rafaga.backend.billing.domain.service.BillingDateCalculator;
import com.rafaga.backend.billing.infrastructure.config.BillingProperties;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Verifies Cloudflare Worker scheduler invocations using HMAC-SHA256 over
 * {@code "<timestamp>.<rawBody>"} with anti-replay timestamp skew validation
 * and constant-time digest comparison.
 */
@Component
@RequiredArgsConstructor
public class BillingSchedulerHmacVerifier {

    public static final String TIMESTAMP_HEADER = "X-Billing-Timestamp";
    public static final String SIGNATURE_HEADER = "X-Billing-Signature";
    private static final String HMAC_ALGORITHM = "HmacSHA256";

    private final BillingProperties billingProperties;
    private final BillingDateCalculator dateCalculator;

    public void verify(String timestampHeader, String signatureHeader, String rawBody) {
        String secret = billingProperties.getScheduler().getHmacSecret();
        if (secret == null || secret.isBlank()) {
            throw unauthorized("Scheduler HMAC secret is not configured");
        }
        if (timestampHeader == null || timestampHeader.isBlank()
                || signatureHeader == null || signatureHeader.isBlank()) {
            throw unauthorized("Missing scheduler authentication headers");
        }

        long timestamp = parseTimestamp(timestampHeader);
        validateClockSkew(timestamp);

        String payload = timestampHeader.trim() + "." + (rawBody == null ? "" : rawBody);
        String expectedHex = computeHmacHex(secret, payload);
        if (!constantTimeEquals(expectedHex, signatureHeader)) {
            throw unauthorized("Invalid scheduler HMAC signature");
        }
    }

    public static String computeHmacHex(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), HMAC_ALGORITHM));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", ex);
        }
    }

    private long parseTimestamp(String timestampHeader) {
        try {
            return Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException ex) {
            throw unauthorized("Invalid X-Billing-Timestamp format");
        }
    }

    private void validateClockSkew(long requestEpochSeconds) {
        long nowSeconds = dateCalculator.now().getEpochSecond();
        long maxSkew = billingProperties.getScheduler().getMaxClockSkewSeconds();
        if (Math.abs(nowSeconds - requestEpochSeconds) > maxSkew) {
            throw unauthorized("Scheduler request timestamp outside allowed window");
        }
    }

    private static boolean constantTimeEquals(String expectedLowerHex, String providedHex) {
        byte[] expected = expectedLowerHex.getBytes(StandardCharsets.UTF_8);
        byte[] provided = providedHex.trim().toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8);
        return MessageDigest.isEqual(expected, provided);
    }

    private static BillingException unauthorized(String message) {
        return new BillingException(BillingErrorCode.BILLING_SCHEDULER_UNAUTHORIZED, message);
    }
}
