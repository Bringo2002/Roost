-- V19: let a client retry creating a listing without creating it twice.
--
-- The app sends one random key with the first save of a new listing. If that
-- request times out after the server has already created the row, the app
-- retries with the same key and the server returns the listing it already has
-- instead of inserting a second one.
--
-- The key is only unique per owner, and only when present: listings made
-- before this, or by a client that sends no key, keep a NULL and are not
-- constrained. The same column is mapped on the Property entity; aws runs with
-- ddl-auto=update, so Hibernate may have added it already, and IF NOT EXISTS
-- tolerates that.

ALTER TABLE properties ADD COLUMN IF NOT EXISTS client_request_id VARCHAR(64);

CREATE UNIQUE INDEX IF NOT EXISTS uq_properties_owner_client_request_id
    ON properties (owner_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
