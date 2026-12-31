-- V25: invitations to an organisation, and the organisation audit log.
--
-- A membership can now be an invitation to a phone number, with no user until
-- someone who has verified that number accepts it. organisation_audit_event
-- records what members do; admin_audit_log stays for platform admins only.
-- It is append-only, in the same way as V15.
--
-- aws runs with ddl-auto=update, so Hibernate may have added the columns or
-- created the table already; every statement tolerates that.

ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS invited_phone VARCHAR(20);
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS invited_by    BIGINT REFERENCES users(id);
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS invited_at    TIMESTAMP;
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS expires_at    TIMESTAMP;
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS accepted_at   TIMESTAMP;
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS ended_by      BIGINT REFERENCES users(id);
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS ended_at      TIMESTAMP;
ALTER TABLE organisation_membership ADD COLUMN IF NOT EXISTS end_reason    VARCHAR(500);
ALTER TABLE organisation_membership ALTER COLUMN user_id DROP NOT NULL;

CREATE TABLE IF NOT EXISTS organisation_audit_event (
    id              BIGSERIAL     PRIMARY KEY,
    organisation_id BIGINT        NOT NULL,
    actor_id        BIGINT        NOT NULL,
    action          VARCHAR(50)   NOT NULL,
    target_type     VARCHAR(30)   NOT NULL,
    target_id       BIGINT,
    reason          VARCHAR(1000),
    before_state    JSONB,
    after_state     JSONB,
    created_at      TIMESTAMP     NOT NULL DEFAULT now()
);
ALTER TABLE organisation_audit_event ALTER COLUMN created_at SET DEFAULT now();

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_membership_user') THEN
        ALTER TABLE organisation_membership
            ADD CONSTRAINT ck_organisation_membership_user
                CHECK (user_id IS NOT NULL OR status IN ('INVITED', 'REMOVED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_membership_invitation') THEN
        ALTER TABLE organisation_membership
            ADD CONSTRAINT ck_organisation_membership_invitation
                CHECK (status <> 'INVITED' OR (invited_phone IS NOT NULL AND expires_at IS NOT NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_organisation_audit_organisation') THEN
        ALTER TABLE organisation_audit_event
            ADD CONSTRAINT fk_organisation_audit_organisation
                FOREIGN KEY (organisation_id) REFERENCES organisation(id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'fk_organisation_audit_actor') THEN
        ALTER TABLE organisation_audit_event
            ADD CONSTRAINT fk_organisation_audit_actor FOREIGN KEY (actor_id) REFERENCES users(id);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_audit_action') THEN
        ALTER TABLE organisation_audit_event
            ADD CONSTRAINT ck_organisation_audit_action CHECK (action ~ '^[A-Z][A-Z0-9_]{2,49}$');
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_audit_target_type') THEN
        ALTER TABLE organisation_audit_event
            ADD CONSTRAINT ck_organisation_audit_target_type CHECK (target_type ~ '^[A-Z][A-Z0-9_]{1,29}$');
    END IF;
END $$;

CREATE UNIQUE INDEX IF NOT EXISTS uq_organisation_membership_invited_phone
    ON organisation_membership (organisation_id, invited_phone) WHERE status = 'INVITED';

CREATE INDEX IF NOT EXISTS idx_organisation_membership_invited_phone
    ON organisation_membership (invited_phone) WHERE status = 'INVITED';

CREATE INDEX IF NOT EXISTS idx_organisation_audit_organisation
    ON organisation_audit_event (organisation_id, created_at DESC);

CREATE OR REPLACE FUNCTION organisation_audit_event_append_only() RETURNS trigger AS $fn$
BEGIN
    RAISE EXCEPTION 'organisation_audit_event is append-only';
END;
$fn$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_organisation_audit_append_only ON organisation_audit_event;
CREATE TRIGGER trg_organisation_audit_append_only
    BEFORE UPDATE OR DELETE ON organisation_audit_event
    FOR EACH ROW EXECUTE FUNCTION organisation_audit_event_append_only();

DROP TRIGGER IF EXISTS trg_organisation_audit_no_truncate ON organisation_audit_event;
CREATE TRIGGER trg_organisation_audit_no_truncate
    BEFORE TRUNCATE ON organisation_audit_event
    FOR EACH STATEMENT EXECUTE FUNCTION organisation_audit_event_append_only();
