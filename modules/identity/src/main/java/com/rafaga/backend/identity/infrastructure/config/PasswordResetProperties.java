package com.rafaga.backend.identity.infrastructure.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "rafaga.identity.password-reset")
public class PasswordResetProperties {
    private Duration ttl = Duration.ofMinutes(15);
    private String from = "Ráfaga <noreply@rafaga.app>";
    private String replyTo = "soporte@rafaga.app";
    private String resetBaseUrl = "https://dashboard.rafaga.app/restablecer-contrasena";
    private String storefrontResetPath = "/restablecer-contrasena";
    private String resendBaseUrl = "https://api.resend.com";
    private String resendApiKey;
    private Duration connectTimeout = Duration.ofSeconds(5);
    private Duration readTimeout = Duration.ofSeconds(10);

    public Duration getTtl() {
        return ttl;
    }

    public void setTtl(Duration ttl) {
        this.ttl = ttl == null || ttl.isNegative() || ttl.isZero() ? Duration.ofMinutes(15) : ttl;
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getReplyTo() {
        return replyTo;
    }

    public void setReplyTo(String replyTo) {
        this.replyTo = replyTo;
    }

    public String getResetBaseUrl() {
        return resetBaseUrl;
    }

    public void setResetBaseUrl(String resetBaseUrl) {
        this.resetBaseUrl = resetBaseUrl;
    }

    public String getStorefrontResetPath() {
        return storefrontResetPath;
    }

    public void setStorefrontResetPath(String storefrontResetPath) {
        this.storefrontResetPath = storefrontResetPath == null || storefrontResetPath.isBlank()
                ? "/restablecer-contrasena"
                : storefrontResetPath.trim();
    }

    public String getResendBaseUrl() {
        return resendBaseUrl;
    }

    public void setResendBaseUrl(String resendBaseUrl) {
        this.resendBaseUrl = resendBaseUrl;
    }

    public String getResendApiKey() {
        return resendApiKey;
    }

    public void setResendApiKey(String resendApiKey) {
        this.resendApiKey = resendApiKey;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }
}
