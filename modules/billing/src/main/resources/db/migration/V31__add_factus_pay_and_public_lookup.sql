-- FactusPay QR/Bre-B metadata on billing_charges and customer document number for public lookup on billing_profiles

ALTER TABLE billing_charges
    ADD COLUMN provider_payment_key VARCHAR(128),
    ADD COLUMN provider_qr_expires_at TIMESTAMPTZ;

ALTER TABLE billing_profiles
    ADD COLUMN customer_document_number VARCHAR(32);

CREATE INDEX idx_billing_profiles_customer_document_number
    ON billing_profiles (customer_document_number)
    WHERE customer_document_number IS NOT NULL;
