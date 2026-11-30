-- V13: index listing_events by user so one user's recent history is a cheap read.
--
-- The For You feed reads a user's recent actions (user_id + a created_at
-- window) on every request. Until now the only indexes were on property_id
-- and created_at, so that read would filter every event in the window by
-- user_id.
--
-- Additive: no rows or columns change. The same index is declared on the
-- ListingEvent entity; aws runs with ddl-auto=update, so Hibernate may have
-- created it already, and IF NOT EXISTS tolerates that.

CREATE INDEX IF NOT EXISTS idx_listing_events_user_created ON listing_events (user_id, created_at);
