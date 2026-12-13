-- Enforce tenant row-level security on tenant_settings (W-06).
-- Platform billing tables (billing_settings, billing_profiles, billing_charges,
-- billing_notifications, billing_payment_events) are intentionally platform-scoped
-- (accessed by SUPER_ADMIN, billing scheduler, and payment webhooks without tenant context).
SELECT enforce_tenant_row_level_security('tenant_settings');
