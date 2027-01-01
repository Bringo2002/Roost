-- V27: who at an organisation is responsible for a listing.
--
-- properties gains the organisation that publishes it and the named contact.
-- Both are null for an individual landlord's listing, where the owner is the
-- publisher and the contact, as before.
--
-- property_assignment gives one person a purpose on one listing. Invitation
-- columns are here now so that caretaker invitations need no constraint change.
--
-- aws runs with ddl-auto=update, so Hibernate may have added the columns or
-- created the table already; every statement tolerates that.

ALTER TABLE properties ADD COLUMN IF NOT EXISTS publisher_organisation_id BIGINT REFERENCES organisation(id);
ALTER TABLE properties ADD COLUMN IF NOT EXISTS contact_user_id           BIGINT REFERENCES users(id);

CREATE TABLE IF NOT EXISTS property_assignment (
    id              BIGSERIAL    PRIMARY KEY,
    property_id     BIGINT       NOT NULL REFERENCES properties(id) ON DELETE CASCADE,
    organisation_id BIGINT       REFERENCES organisation(id),
    user_id         BIGINT       REFERENCES users(id),
    invited_phone   VARCHAR(20),
    assignment_type VARCHAR(20)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    valid_from      TIMESTAMP,
    valid_until     TIMESTAMP,
    granted_by      BIGINT       NOT NULL REFERENCES users(id),
    granted_at      TIMESTAMP    NOT NULL DEFAULT now(),
    changed_by      BIGINT       REFERENCES users(id),
    changed_at      TIMESTAMP,
    revoked_by      BIGINT       REFERENCES users(id),
    revoked_at      TIMESTAMP,
    revoke_reason   VARCHAR(500)
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_properties_publisher_contact') THEN
        ALTER TABLE properties
            ADD CONSTRAINT ck_properties_publisher_contact
                CHECK ((publisher_organisation_id IS NULL) = (contact_user_id IS NULL));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_property_assignment_type') THEN
        ALTER TABLE property_assignment
            ADD CONSTRAINT ck_property_assignment_type CHECK (assignment_type IN ('MANAGER', 'CARETAKER'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_property_assignment_status') THEN
        ALTER TABLE property_assignment
            ADD CONSTRAINT ck_property_assignment_status
                CHECK (status IN ('INVITED', 'ACTIVE', 'REVOKED', 'EXPIRED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_property_assignment_person') THEN
        ALTER TABLE property_assignment
            ADD CONSTRAINT ck_property_assignment_person CHECK (
                (status <> 'ACTIVE' OR user_id IS NOT NULL)
                AND (status <> 'INVITED' OR invited_phone IS NOT NULL));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_properties_publisher_organisation
    ON properties (publisher_organisation_id);
CREATE INDEX IF NOT EXISTS idx_properties_contact_user
    ON properties (contact_user_id);

CREATE UNIQUE INDEX IF NOT EXISTS uq_property_assignment_current
    ON property_assignment (property_id, user_id, assignment_type) WHERE status IN ('INVITED', 'ACTIVE');
CREATE UNIQUE INDEX IF NOT EXISTS uq_property_assignment_invited_phone
    ON property_assignment (property_id, invited_phone, assignment_type) WHERE status = 'INVITED';
CREATE INDEX IF NOT EXISTS idx_property_assignment_property
    ON property_assignment (property_id);
CREATE INDEX IF NOT EXISTS idx_property_assignment_user
    ON property_assignment (user_id);
CREATE INDEX IF NOT EXISTS idx_property_assignment_organisation
    ON property_assignment (organisation_id);
