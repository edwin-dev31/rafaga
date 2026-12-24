-- V4__create_billing_module.sql
-- Platform Billing Module Schema (microservice-extractable: no external FKs to other modules)

-- 1. Global editable billing settings (singleton row id = 1)
CREATE TABLE billing_settings (
    id                            SMALLINT PRIMARY KEY CHECK (id = 1),
    default_payment_provider      VARCHAR(32)  NOT NULL DEFAULT 'WOMPI',
    default_dev_first_percent     SMALLINT     NOT NULL DEFAULT 25 CHECK (default_dev_first_percent BETWEEN 1 AND 99),
    default_dev_second_percent    SMALLINT     NOT NULL DEFAULT 75 CHECK (default_dev_second_percent BETWEEN 1 AND 99),
    default_dev_first_due_days    SMALLINT     NOT NULL DEFAULT 2  CHECK (default_dev_first_due_days >= 1),
    default_dev_second_due_days   SMALLINT     NOT NULL DEFAULT 3  CHECK (default_dev_second_due_days >= 1),
    monthly_reminder_days_before  SMALLINT     NOT NULL DEFAULT 3  CHECK (monthly_reminder_days_before >= 1),
    monthly_send_due_day_reminder BOOLEAN      NOT NULL DEFAULT TRUE,
    monthly_grace_days            SMALLINT     NOT NULL DEFAULT 1  CHECK (monthly_grace_days >= 1),
    internal_alert_emails         JSONB        NOT NULL DEFAULT '["edwin@rafaga.app","sergio@rafaga.app"]'::jsonb,
    sender_email                  VARCHAR(255) NOT NULL DEFAULT 'facturacion@rafaga.app',
    timezone                      VARCHAR(64)  NOT NULL DEFAULT 'America/Bogota',
    plan_defaults                 JSONB        NOT NULL DEFAULT '{
        "starter":    {"developmentTotalCop": 499000,  "monthlyAmountCop": 119900},
        "pro":        {"developmentTotalCop": 799000,  "monthlyAmountCop": 219900},
        "enterprise": {"developmentTotalCop": 1490000, "monthlyAmountCop": 449900}
    }'::jsonb,
    updated_at                    TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_by                    VARCHAR(255),
    CONSTRAINT chk_dev_percent_sum CHECK (default_dev_first_percent + default_dev_second_percent = 100)
);

INSERT INTO billing_settings (id) VALUES (1);

-- 2. Commercial profile per tenant (logical 1:1 reference to tenant_id, no external FK)
CREATE TABLE billing_profiles (
    id                      UUID         PRIMARY KEY,
    tenant_id               VARCHAR(64)  NOT NULL UNIQUE,
    tenant_name_snapshot    VARCHAR(255) NOT NULL,
    plan_id_snapshot        VARCHAR(64)  NOT NULL,
    billing_email           VARCHAR(255) NOT NULL,
    development_total_cop   BIGINT       NOT NULL CHECK (development_total_cop > 0),
    development_first_cop   BIGINT       NOT NULL CHECK (development_first_cop > 0),
    development_second_cop  BIGINT       NOT NULL CHECK (development_second_cop > 0),
    monthly_amount_cop      BIGINT       NOT NULL CHECK (monthly_amount_cop > 0),
    subscription_status     VARCHAR(20)  NOT NULL DEFAULT 'INACTIVE'
                            CHECK (subscription_status IN ('INACTIVE', 'ACTIVE', 'PAUSED')),
    subscription_start_date DATE,
    billing_day_of_month    SMALLINT     CHECK (billing_day_of_month BETWEEN 1 AND 31),
    next_due_date           DATE,
    notes                   TEXT,
    created_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_by              VARCHAR(255) NOT NULL,
    updated_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_by              VARCHAR(255) NOT NULL,
    CONSTRAINT chk_profile_dev_sum CHECK (development_first_cop + development_second_cop = development_total_cop)
);

CREATE INDEX idx_billing_profiles_active_next_due
    ON billing_profiles (subscription_status, next_due_date)
    WHERE subscription_status = 'ACTIVE';

-- 3. Issued charges (provider-agnostic and immutable in amount once issued)
CREATE TABLE billing_charges (
    id                       UUID         PRIMARY KEY,
    tenant_id                VARCHAR(64)  NOT NULL,
    billing_profile_id       UUID         NOT NULL REFERENCES billing_profiles(id) ON DELETE RESTRICT,
    charge_type              VARCHAR(32)  NOT NULL
                             CHECK (charge_type IN ('DEVELOPMENT_FIRST', 'DEVELOPMENT_SECOND', 'MONTHLY')),
    status                   VARCHAR(20)  NOT NULL
                             CHECK (status IN ('PENDING', 'PAID', 'OVERDUE', 'CANCELLED')),
    billing_period           CHAR(7),
    concept                  VARCHAR(255) NOT NULL,
    amount_cop               BIGINT       NOT NULL CHECK (amount_cop > 0),
    currency                 CHAR(3)      NOT NULL DEFAULT 'COP' CHECK (currency = 'COP'),
    issue_date               DATE         NOT NULL,
    due_date                 DATE         NOT NULL,
    reference                VARCHAR(100) NOT NULL UNIQUE,
    payment_provider         VARCHAR(32)  NOT NULL,
    provider_payment_link_id VARCHAR(128),
    provider_payment_url     TEXT,
    provider_transaction_id  VARCHAR(128),
    payment_method_type      VARCHAR(64),
    paid_at                  TIMESTAMPTZ,
    overdue_at               TIMESTAMPTZ,
    cancelled_at             TIMESTAMPTZ,
    cancel_reason            TEXT,
    created_at               TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    created_by               VARCHAR(255) NOT NULL,
    updated_at               TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    CONSTRAINT chk_monthly_has_period CHECK (
        (charge_type = 'MONTHLY' AND billing_period IS NOT NULL)
        OR (charge_type <> 'MONTHLY' AND billing_period IS NULL)
    )
);

CREATE UNIQUE INDEX uq_billing_charge_provider_link
    ON billing_charges (payment_provider, provider_payment_link_id)
    WHERE provider_payment_link_id IS NOT NULL;

CREATE UNIQUE INDEX uq_billing_charge_provider_tx
    ON billing_charges (payment_provider, provider_transaction_id)
    WHERE provider_transaction_id IS NOT NULL;

CREATE UNIQUE INDEX uq_billing_charge_monthly_period
    ON billing_charges (tenant_id, billing_period)
    WHERE charge_type = 'MONTHLY' AND status <> 'CANCELLED';

CREATE UNIQUE INDEX uq_billing_charge_dev_active
    ON billing_charges (tenant_id, charge_type)
    WHERE charge_type IN ('DEVELOPMENT_FIRST', 'DEVELOPMENT_SECOND') AND status <> 'CANCELLED';

CREATE INDEX idx_billing_charges_status_due
    ON billing_charges (status, due_date);

CREATE INDEX idx_billing_charges_tenant_created
    ON billing_charges (tenant_id, created_at DESC);

-- 4. Idempotent email notifications sent via Resend
CREATE TABLE billing_notifications (
    id                UUID         PRIMARY KEY,
    charge_id         UUID         REFERENCES billing_charges(id) ON DELETE RESTRICT,
    tenant_id         VARCHAR(64)  NOT NULL,
    notification_type VARCHAR(40)  NOT NULL,
    recipients        JSONB        NOT NULL,
    subject           VARCHAR(255) NOT NULL,
    status            VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING', 'SENT', 'FAILED', 'EXHAUSTED')),
    idempotency_key   VARCHAR(255) NOT NULL UNIQUE,
    provider_msg_id   VARCHAR(128),
    attempts          SMALLINT     NOT NULL DEFAULT 0,
    last_error        TEXT,
    sent_at           TIMESTAMPTZ,
    created_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    updated_at        TIMESTAMPTZ  NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_billing_notifications_retry
    ON billing_notifications (status, attempts)
    WHERE status = 'FAILED';

-- 5. Idempotent payment gateway webhook audit log
CREATE TABLE billing_payment_events (
    id                       UUID         PRIMARY KEY,
    payment_provider         VARCHAR(32)  NOT NULL,
    provider_event_key       VARCHAR(255) NOT NULL,
    event_type               VARCHAR(64)  NOT NULL,
    provider_transaction_id  VARCHAR(128),
    provider_payment_link_id VARCHAR(128),
    transaction_status       VARCHAR(32),
    amount_in_minor_units    BIGINT,
    currency                 VARCHAR(10),
    charge_id                UUID         REFERENCES billing_charges(id) ON DELETE SET NULL,
    processing_result        VARCHAR(32)  NOT NULL
                             CHECK (processing_result IN ('PROCESSED', 'IGNORED', 'DUPLICATE', 'DISCREPANCY')),
    discrepancy_reason       TEXT,
    raw_payload              JSONB        NOT NULL,
    received_at              TIMESTAMPTZ  NOT NULL DEFAULT NOW(),
    processed_at             TIMESTAMPTZ,
    CONSTRAINT uq_billing_payment_event UNIQUE (payment_provider, provider_event_key)
);
