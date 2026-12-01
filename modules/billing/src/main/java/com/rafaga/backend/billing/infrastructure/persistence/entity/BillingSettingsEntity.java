package com.rafaga.backend.billing.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "billing_settings")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingSettingsEntity {

    @Id
    private short id;

    @Column(name = "default_payment_provider", nullable = false, length = 32)
    private String defaultPaymentProvider;

    @Column(name = "default_dev_first_percent", nullable = false)
    private short defaultDevFirstPercent;

    @Column(name = "default_dev_second_percent", nullable = false)
    private short defaultDevSecondPercent;

    @Column(name = "default_dev_first_due_days", nullable = false)
    private short defaultDevFirstDueDays;

    @Column(name = "default_dev_second_due_days", nullable = false)
    private short defaultDevSecondDueDays;

    @Column(name = "monthly_reminder_days_before", nullable = false)
    private short monthlyReminderDaysBefore;

    @Column(name = "monthly_send_due_day_reminder", nullable = false)
    private boolean monthlySendDueDayReminder;

    @Column(name = "monthly_grace_days", nullable = false)
    private short monthlyGraceDays;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "internal_alert_emails", nullable = false, columnDefinition = "jsonb")
    private String internalAlertEmailsJson;

    @Column(name = "sender_email", nullable = false)
    private String senderEmail;

    @Column(name = "timezone", nullable = false, length = 64)
    private String timezone;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "plan_defaults", nullable = false, columnDefinition = "jsonb")
    private String planDefaultsJson;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by")
    private String updatedBy;
}
