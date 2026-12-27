package com.rafaga.backend.infrastructure.alerts;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "rafaga.alerts")
public class OperationalAlertProperties {
    private boolean enabled = false;
    private List<String> recipients = List.of();
    private String from = "Ráfaga <noreply@rafaga.app>";
    private String environment = "default";
    private Duration cooldown = Duration.ofMinutes(15);
    private Duration checkInterval = Duration.ofMinutes(5);
    private int heapUsageThresholdPercent = 85;
    private int dbPoolUsageThresholdPercent = 85;
    private long gatewayMaxConfigAgeSeconds = 120;
    private String resendBaseUrl = "https://api.resend.com";
    private String resendApiKey = "";
    private Duration connectTimeout = Duration.ofSeconds(2);
    private Duration readTimeout = Duration.ofSeconds(5);

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public List<String> getRecipients() {
        return recipients;
    }

    public void setRecipients(List<String> recipients) {
        if (recipients == null) {
            this.recipients = List.of();
            return;
        }
        this.recipients = recipients.stream()
                .filter(item -> item != null && !item.isBlank())
                .map(String::trim)
                .distinct()
                .toList();
    }

    public String getFrom() {
        return from;
    }

    public void setFrom(String from) {
        this.from = from;
    }

    public String getEnvironment() {
        return environment;
    }

    public void setEnvironment(String environment) {
        this.environment = environment;
    }

    public Duration getCooldown() {
        return cooldown;
    }

    public void setCooldown(Duration cooldown) {
        this.cooldown = cooldown;
    }

    public Duration getCheckInterval() {
        return checkInterval;
    }

    public void setCheckInterval(Duration checkInterval) {
        this.checkInterval = checkInterval;
    }

    public int getHeapUsageThresholdPercent() {
        return heapUsageThresholdPercent;
    }

    public void setHeapUsageThresholdPercent(int heapUsageThresholdPercent) {
        this.heapUsageThresholdPercent = heapUsageThresholdPercent;
    }

    public int getDbPoolUsageThresholdPercent() {
        return dbPoolUsageThresholdPercent;
    }

    public void setDbPoolUsageThresholdPercent(int dbPoolUsageThresholdPercent) {
        this.dbPoolUsageThresholdPercent = dbPoolUsageThresholdPercent;
    }

    public long getGatewayMaxConfigAgeSeconds() {
        return gatewayMaxConfigAgeSeconds;
    }

    public void setGatewayMaxConfigAgeSeconds(long gatewayMaxConfigAgeSeconds) {
        this.gatewayMaxConfigAgeSeconds = gatewayMaxConfigAgeSeconds;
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
