-- V18: Add the columns, keys and indexes that only Hibernate (ddl-auto=update)
-- used to add.
--
-- V17 created the tables that had no migration. This does the same for the
-- columns that entities map but no migration adds, so a database built from the
-- migrations alone matches the entities, and spring.jpa.hibernate.ddl-auto can
-- move to validate. Production already has every one of them, added by
-- Hibernate, so each statement is guarded and does nothing there. Column types
-- are the ones Hibernate itself generates.
--
-- Three columns are NOT NULL in the entities (applications.full_name,
-- community_checks.respondent_id, property_reports.reported_by_id). They are
-- added here without NOT NULL: on a database that has rows but lacks the column,
-- adding a NOT NULL column would fail this migration and stop the app from
-- starting. The application still always sets them, and validate does not check
-- nullability.
--
-- The two foreign keys are added NOT VALID (enforced for new rows, existing rows
-- not re-checked), as V16 does. A unique rule that existing duplicates would
-- break is skipped with a notice instead of failing the migration.
--
-- Not repeated here: the unique rules on chat_visibility and message_reactions.
-- V12 already creates equivalent ones.

ALTER TABLE applications
    ADD COLUMN IF NOT EXISTS employment_status VARCHAR(255),
    ADD COLUMN IF NOT EXISTS full_name         VARCHAR(255),
    ADD COLUMN IF NOT EXISTS monthly_income    DOUBLE PRECISION,
    ADD COLUMN IF NOT EXISTS national_id       VARCHAR(255);

ALTER TABLE community_checks
    ADD COLUMN IF NOT EXISTS location_accurate BOOLEAN,
    ADD COLUMN IF NOT EXISTS photos_accurate   BOOLEAN,
    ADD COLUMN IF NOT EXISTS price_accurate    BOOLEAN,
    ADD COLUMN IF NOT EXISTS visited           BOOLEAN,
    ADD COLUMN IF NOT EXISTS would_recommend   BOOLEAN,
    ADD COLUMN IF NOT EXISTS respondent_id     BIGINT;

ALTER TABLE listing_events
    ADD COLUMN IF NOT EXISTS anonymous_id VARCHAR(64);

ALTER TABLE properties
    ADD COLUMN IF NOT EXISTS country                VARCHAR(255),
    ADD COLUMN IF NOT EXISTS document_verified      BOOLEAN,
    ADD COLUMN IF NOT EXISTS image_url              VARCHAR(255),
    ADD COLUMN IF NOT EXISTS photo_rejected         BOOLEAN,
    ADD COLUMN IF NOT EXISTS photo_rejected_at      TIMESTAMP,
    ADD COLUMN IF NOT EXISTS photo_rejection_reason TEXT,
    ADD COLUMN IF NOT EXISTS reminded_at            TIMESTAMP,
    ADD COLUMN IF NOT EXISTS type                   VARCHAR(255),
    ADD COLUMN IF NOT EXISTS verified               BOOLEAN;

ALTER TABLE property_reports
    ADD COLUMN IF NOT EXISTS details        TEXT,
    ADD COLUMN IF NOT EXISTS reported_by_id BIGINT;

ALTER TABLE users
    ADD COLUMN IF NOT EXISTS device_token TEXT;

-- The two indexes the ListingEvent entity declares (V13 added the third).
CREATE INDEX IF NOT EXISTS idx_listing_events_property_created ON listing_events (property_id, created_at);
CREATE INDEX IF NOT EXISTS idx_listing_events_created ON listing_events (created_at);

-- Foreign keys for the two new reference columns. Any foreign key on the
-- column counts, whatever it is named.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
        WHERE c.conrelid = 'community_checks'::regclass AND c.contype = 'f' AND a.attname = 'respondent_id'
    ) THEN
        ALTER TABLE community_checks
            ADD CONSTRAINT fk3jrx848feucp03ybmklu0b1k4
            FOREIGN KEY (respondent_id) REFERENCES users (id) NOT VALID;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint c
        JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey)
        WHERE c.conrelid = 'property_reports'::regclass AND c.contype = 'f' AND a.attname = 'reported_by_id'
    ) THEN
        ALTER TABLE property_reports
            ADD CONSTRAINT fkfvnhda3eq8y1xvym5ufvkkr53
            FOREIGN KEY (reported_by_id) REFERENCES users (id) NOT VALID;
    END IF;
END $$;

-- One review per tenant per listing, and one report per user per listing.
-- Hibernate's own constraint names are kept so that a later ddl-auto=update
-- does not add a second copy.
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'reviews'::regclass AND conname = 'ukj0xnnif189vr0rptd0yy3g2jh'
    ) THEN
        BEGIN
            ALTER TABLE reviews
                ADD CONSTRAINT ukj0xnnif189vr0rptd0yy3g2jh UNIQUE (property_id, reviewer_id);
        EXCEPTION WHEN unique_violation THEN
            RAISE NOTICE 'reviews has duplicate (property_id, reviewer_id) rows; unique rule not added';
        END;
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conrelid = 'property_reports'::regclass AND conname = 'uk_property_reporter'
    ) THEN
        BEGIN
            ALTER TABLE property_reports
                ADD CONSTRAINT uk_property_reporter UNIQUE (property_id, reported_by_id);
        EXCEPTION WHEN unique_violation THEN
            RAISE NOTICE 'property_reports has duplicate (property_id, reported_by_id) rows; unique rule not added';
        END;
    END IF;
END $$;
