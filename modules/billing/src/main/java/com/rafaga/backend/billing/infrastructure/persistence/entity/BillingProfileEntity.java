package com.rafaga.backend.billing.infrastructure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "billing_profiles")
@Getter
@Setter
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class BillingProfileEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, unique = true, length = 64)
    private String tenantId;

    @Column(name = "tenant_name_snapshot", nullable = false)
    private String tenantNameSnapshot;

    @Column(name = "plan_id_snapshot", nullable = false, length = 64)
    private String planIdSnapshot;

    @Column(name = "billing_email", nullable = false)
    private String billingEmail;

    @Column(name = "customer_document_number", length = 32)
    private String customerDocumentNumber;

    @Column(name = "development_total_cop", nullable = false)
    private long developmentTotalCop;

    @Column(name = "development_first_cop", nullable = false)
    private long developmentFirstCop;

    @Column(name = "development_second_cop", nullable = false)
    private long developmentSecondCop;

    @Column(name = "monthly_amount_cop", nullable = false)
    private long monthlyAmountCop;

    @Column(name = "subscription_status", nullable = false, length = 20)
    private String subscriptionStatus;

    @Column(name = "subscription_start_date")
    private LocalDate subscriptionStartDate;

    @Column(name = "billing_day_of_month")
    private Short billingDayOfMonth;

    @Column(name = "next_due_date")
    private LocalDate nextDueDate;

    @Column(name = "notes")
    private String notes;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false)
    private String updatedBy;
}
