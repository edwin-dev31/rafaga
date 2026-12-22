package com.rafaga.backend.billing.infrastructure.config;

import java.time.Duration;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Getter
@Setter
@ConfigurationProperties(prefix = "rafaga.billing")
public class BillingProperties {

    private Providers providers = new Providers();
    private Resend resend = new Resend();
    private Scheduler scheduler = new Scheduler();

    @Getter
    @Setter
    public static class Providers {
        private Wompi wompi = new Wompi();
        private FactusPay factusPay = new FactusPay();
    }

    @Getter
    @Setter
    public static class Wompi {
        private String baseUrl = "https://sandbox.wompi.co";
        private String checkoutBaseUrl = "https://checkout.wompi.co/l";
        private String privateKey = "";
        private String eventsSecret = "";
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(10);
    }

    @Getter
    @Setter
    public static class FactusPay {
        private String baseUrl = "";
        private String checkoutBaseUrl = "";
        private String apiToken = "";
        private String webhookKey = "";
        private int qrExpirationSeconds = 86400;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(10);
    }

    @Getter
    @Setter
    public static class Resend {
        private String baseUrl = "https://api.resend.com";
        private String apiKey = "";
        private int maxRetries = 3;
        private Duration connectTimeout = Duration.ofSeconds(5);
        private Duration readTimeout = Duration.ofSeconds(10);
    }

    @Getter
    @Setter
    public static class Scheduler {
        private String hmacSecret = "";
        private long maxClockSkewSeconds = 300L;
    }
}
