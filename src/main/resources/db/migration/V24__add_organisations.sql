-- V24: organisations and their members.
--
-- organisation: a property management company. It starts as DRAFT; later
-- statuses are set by verification review. organisation_membership: which
-- user belongs to which organisation, and as what. Every role and status is
-- listed now so later changes need no constraint change. A person has at most
-- one membership per organisation that is not REMOVED.
--
-- Also indexes properties.owner_id, which the owner queries filter on.
--
-- aws runs with ddl-auto=update, so Hibernate may already have created these
-- tables from the entities; every statement tolerates that, and constraints
-- and indexes are added in steps that run either way.

CREATE TABLE IF NOT EXISTS organisation (
    id                  BIGSERIAL    PRIMARY KEY,
    legal_name          VARCHAR(200) NOT NULL,
    display_name        VARCHAR(120),
    registration_number VARCHAR(100),
    registered_country  VARCHAR(2),
    status              VARCHAR(20)  NOT NULL DEFAULT 'DRAFT',
    status_reason       VARCHAR(500),
    created_by          BIGINT       NOT NULL REFERENCES users(id),
    created_at          TIMESTAMP    NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS organisation_membership (
    id              BIGSERIAL   PRIMARY KEY,
    organisation_id BIGINT      NOT NULL REFERENCES organisation(id),
    user_id         BIGINT      NOT NULL REFERENCES users(id),
    role            VARCHAR(20) NOT NULL,
    status          VARCHAR(20) NOT NULL,
    created_at      TIMESTAMP   NOT NULL DEFAULT now()
);

DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_status') THEN
        ALTER TABLE organisation
            ADD CONSTRAINT ck_organisation_status CHECK (status IN
                ('DRAFT', 'PENDING_REVIEW', 'VERIFIED', 'REJECTED', 'SUSPENDED', 'REVOKED'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_membership_role') THEN
        ALTER TABLE organisation_membership
            ADD CONSTRAINT ck_organisation_membership_role CHECK (role IN
                ('ORG_ADMIN', 'MANAGER', 'STAFF'));
    END IF;
    IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_organisation_membership_status') THEN
        ALTER TABLE organisation_membership
            ADD CONSTRAINT ck_organisation_membership_status CHECK (status IN
                ('INVITED', 'ACTIVE', 'SUSPENDED', 'REMOVED'));
    END IF;
END $$;

CREATE INDEX IF NOT EXISTS idx_organisation_created_by
    ON organisation (created_by);

CREATE UNIQUE INDEX IF NOT EXISTS uq_organisation_membership_current
    ON organisation_membership (organisation_id, user_id) WHERE status <> 'REMOVED';

CREATE INDEX IF NOT EXISTS idx_organisation_membership_user
    ON organisation_membership (user_id);

CREATE INDEX IF NOT EXISTS idx_organisation_membership_organisation
    ON organisation_membership (organisation_id);

CREATE INDEX IF NOT EXISTS idx_properties_owner_id
    ON properties (owner_id);
