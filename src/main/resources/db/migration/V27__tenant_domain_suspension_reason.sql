-- Track why a tenant domain was suspended so tenant reactivation only restores
-- domains suspended due to tenant deactivation (not manually suspended domains).
ALTER TABLE tenant_domains ADD COLUMN suspension_reason VARCHAR(32);
