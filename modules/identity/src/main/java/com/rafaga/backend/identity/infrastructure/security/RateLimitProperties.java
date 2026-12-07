package com.rafaga.backend.identity.infrastructure.security;

import java.time.Duration;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Limits for public or expensive operations. Values are intentionally kept in
 * configuration so production can tune them without a code release.
 */
@ConfigurationProperties(prefix = "rafaga.rate-limit")
public class RateLimitProperties implements InitializingBean {
    private boolean enabled = true;
    private Duration window = Duration.ofMinutes(1);
    private int loginPerWindow = 10;
    private int tokenRefreshPerWindow = 30;
    private int logoutPerWindow = 20;
    private int passwordChangePerWindow = 5;
    private int forgotPasswordPerWindow = 5;
    private int resetPasswordPerWindow = 5;
    private int registrationPerWindow = 3;
    private int mediaUploadPerWindow = 12;
    private int mediaConfirmationPerWindow = 24;
    private int guestCartMutationPerWindow = 30;
    private int checkoutPerWindow = 8;
    private int orderCreationPerWindow = 12;
    private int maxFallbackEntries = 10_000;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public Duration getWindow() {
        return window;
    }

    public void setWindow(Duration window) {
        this.window = window;
    }

    public int getLoginPerWindow() {
        return loginPerWindow;
    }

    public void setLoginPerWindow(int loginPerWindow) {
        this.loginPerWindow = loginPerWindow;
    }

    public int getTokenRefreshPerWindow() {
        return tokenRefreshPerWindow;
    }

    public void setTokenRefreshPerWindow(int tokenRefreshPerWindow) {
        this.tokenRefreshPerWindow = tokenRefreshPerWindow;
    }

    public int getLogoutPerWindow() {
        return logoutPerWindow;
    }

    public void setLogoutPerWindow(int logoutPerWindow) {
        this.logoutPerWindow = logoutPerWindow;
    }

    public int getPasswordChangePerWindow() {
        return passwordChangePerWindow;
    }

    public void setPasswordChangePerWindow(int passwordChangePerWindow) {
        this.passwordChangePerWindow = passwordChangePerWindow;
    }

    public int getForgotPasswordPerWindow() {
        return forgotPasswordPerWindow;
    }

    public void setForgotPasswordPerWindow(int forgotPasswordPerWindow) {
        this.forgotPasswordPerWindow = forgotPasswordPerWindow;
    }

    public int getResetPasswordPerWindow() {
        return resetPasswordPerWindow;
    }

    public void setResetPasswordPerWindow(int resetPasswordPerWindow) {
        this.resetPasswordPerWindow = resetPasswordPerWindow;
    }

    public int getRegistrationPerWindow() {
        return registrationPerWindow;
    }

    public void setRegistrationPerWindow(int registrationPerWindow) {
        this.registrationPerWindow = registrationPerWindow;
    }

    public int getMediaUploadPerWindow() {
        return mediaUploadPerWindow;
    }

    public void setMediaUploadPerWindow(int mediaUploadPerWindow) {
        this.mediaUploadPerWindow = mediaUploadPerWindow;
    }

    public int getMediaConfirmationPerWindow() {
        return mediaConfirmationPerWindow;
    }

    public void setMediaConfirmationPerWindow(int mediaConfirmationPerWindow) {
        this.mediaConfirmationPerWindow = mediaConfirmationPerWindow;
    }

    public int getGuestCartMutationPerWindow() {
        return guestCartMutationPerWindow;
    }

    public void setGuestCartMutationPerWindow(int guestCartMutationPerWindow) {
        this.guestCartMutationPerWindow = guestCartMutationPerWindow;
    }

    public int getCheckoutPerWindow() {
        return checkoutPerWindow;
    }

    public void setCheckoutPerWindow(int checkoutPerWindow) {
        this.checkoutPerWindow = checkoutPerWindow;
    }

    public int getOrderCreationPerWindow() {
        return orderCreationPerWindow;
    }

    public void setOrderCreationPerWindow(int orderCreationPerWindow) {
        this.orderCreationPerWindow = orderCreationPerWindow;
    }

    public int getMaxFallbackEntries() {
        return maxFallbackEntries;
    }

    public void setMaxFallbackEntries(int maxFallbackEntries) {
        this.maxFallbackEntries = maxFallbackEntries;
    }

    @Override
    public void afterPropertiesSet() {
        validate();
    }

    public void validate() {
        if (window == null || window.isNegative() || window.isZero()) {
            throw new IllegalStateException("rafaga.rate-limit.window must be positive");
        }
        requirePositive("login-per-window", loginPerWindow);
        requirePositive("token-refresh-per-window", tokenRefreshPerWindow);
        requirePositive("logout-per-window", logoutPerWindow);
        requirePositive("password-change-per-window", passwordChangePerWindow);
        requirePositive("forgot-password-per-window", forgotPasswordPerWindow);
        requirePositive("reset-password-per-window", resetPasswordPerWindow);
        requirePositive("registration-per-window", registrationPerWindow);
        requirePositive("media-upload-per-window", mediaUploadPerWindow);
        requirePositive("media-confirmation-per-window", mediaConfirmationPerWindow);
        requirePositive("guest-cart-mutation-per-window", guestCartMutationPerWindow);
        requirePositive("checkout-per-window", checkoutPerWindow);
        requirePositive("order-creation-per-window", orderCreationPerWindow);
        requirePositive("max-fallback-entries", maxFallbackEntries);
    }

    private static void requirePositive(String property, int value) {
        if (value < 1) {
            throw new IllegalStateException("rafaga.rate-limit." + property + " must be at least 1");
        }
    }
}
