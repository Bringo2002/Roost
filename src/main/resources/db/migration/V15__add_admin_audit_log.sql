-- V15: Admin audit log.
--
-- Every state-changing action an admin takes (disabling a user, hiding or
-- deleting a listing, changing a role, ...) is recorded here by the service
-- layer, in the same transaction as the change itself. The table answers
-- "who did what to which record, when, from where, and why".
--
-- Design notes:
--   * Append-only. A trigger rejects UPDATE, DELETE and TRUNCATE, the same
--     way verification_audit_event does (V6). Corrections are new rows.
--   * target_type + target_id is a soft reference with no foreign key, on
--     purpose: an admin can delete the thing the row describes, and the audit
--     row has to outlive it. before_state holds a snapshot taken at the time.
--   * actor_id is a real foreign key. Account erasure anonymizes the users row
--     instead of deleting it, so the reference stays valid. actor_email is a
--     snapshot, because erasure rewrites the email on the users row.
--   * action and target_type are format-checked, not enumerated. A closed list
--     would need a new migration for every new admin action, and Flyway
--     checksums mean an old one can never be edited. The service layer owns the
--     vocabulary.

CREATE TABLE IF NOT EXISTS admin_audit_log (
    id            BIGSERIAL PRIMARY KEY,
    actor_id      BIGINT        NOT NULL REFERENCES users(id),
    actor_email   VARCHAR(255)  NOT NULL,
    action        VARCHAR(50)   NOT NULL,
    target_type   VARCHAR(30)   NOT NULL,
    target_id     BIGINT,
    reason        VARCHAR(1000),
    before_state  JSONB,
    after_state   JSONB,
    ip_address    VARCHAR(45),
    user_agent    VARCHAR(500),
    created_at    TIMESTAMP     NOT NULL DEFAULT NOW(),
    CONSTRAINT ck_admin_audit_log_action
        CHECK (action ~ '^[A-Z][A-Z0-9_]{2,49}$'),
    CONSTRAINT ck_admin_audit_log_target_type
        CHECK (target_type ~ '^[A-Z][A-Z0-9_]{1,29}$')
);

-- The viewer lists newest first, then narrows by admin, by record, or by action.
CREATE INDEX IF NOT EXISTS idx_admin_audit_log_created_at ON admin_audit_log (created_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_log_actor      ON admin_audit_log (actor_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_log_target     ON admin_audit_log (target_type, target_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_admin_audit_log_action     ON admin_audit_log (action, created_at DESC);

-- ── Audit trail is append-only ───────────────────────────────────────────────
CREATE OR REPLACE FUNCTION admin_audit_log_append_only() RETURNS trigger AS $fn$
BEGIN
    RAISE EXCEPTION 'admin_audit_log is append-only';
END;
$fn$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_admin_audit_log_append_only ON admin_audit_log;
CREATE TRIGGER trg_admin_audit_log_append_only
    BEFORE UPDATE OR DELETE ON admin_audit_log
    FOR EACH ROW EXECUTE FUNCTION admin_audit_log_append_only();

-- Row triggers do not fire for TRUNCATE, so it gets a statement-level one.
DROP TRIGGER IF EXISTS trg_admin_audit_log_no_truncate ON admin_audit_log;
CREATE TRIGGER trg_admin_audit_log_no_truncate
    BEFORE TRUNCATE ON admin_audit_log
    FOR EACH STATEMENT EXECUTE FUNCTION admin_audit_log_append_only();
