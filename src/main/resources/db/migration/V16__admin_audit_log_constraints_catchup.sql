-- V16: Make sure admin_audit_log has the V15 rules, whoever created the table.
--
-- V15 declared the foreign key and the two CHECK constraints inside
-- CREATE TABLE IF NOT EXISTS. aws runs with ddl-auto=update, so Hibernate may
-- create the table from the AdminAuditLog entity before V15 runs; V15 then
-- skips the table, and the table is left without the foreign key, the CHECKs
-- and the created_at default (its indexes and triggers are separate statements
-- and are still created).
--
-- This adds each missing rule on its own, in the same way V9 does. Where V15
-- created the table, every step finds its rule already there and does nothing.
-- V15 itself is left alone, because Flyway checksums an applied migration.
--
-- Each rule is added NOT VALID: it is enforced for every new row, but rows
-- already in the table are not re-checked. The log is append-only, so a bad
-- row from before the rules existed could never be corrected or removed, and
-- a plain ADD CONSTRAINT would then fail the migration and stop the app from
-- starting with no way out.

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'admin_audit_log'::regclass AND conname = 'ck_admin_audit_log_action'
    ) THEN
        ALTER TABLE admin_audit_log
            ADD CONSTRAINT ck_admin_audit_log_action CHECK (action ~ '^[A-Z][A-Z0-9_]{2,49}$') NOT VALID;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'admin_audit_log'::regclass AND conname = 'ck_admin_audit_log_target_type'
    ) THEN
        ALTER TABLE admin_audit_log
            ADD CONSTRAINT ck_admin_audit_log_target_type CHECK (target_type ~ '^[A-Z][A-Z0-9_]{1,29}$') NOT VALID;
    END IF;

    -- Any foreign key from the table to users counts, whatever it is named.
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'admin_audit_log'::regclass
          AND contype = 'f'
          AND confrelid = 'users'::regclass
    ) THEN
        ALTER TABLE admin_audit_log
            ADD CONSTRAINT fk_admin_audit_log_actor FOREIGN KEY (actor_id) REFERENCES users(id) NOT VALID;
    END IF;
END
$$;

-- Setting a default that is already set is harmless.
ALTER TABLE admin_audit_log ALTER COLUMN created_at SET DEFAULT NOW();
