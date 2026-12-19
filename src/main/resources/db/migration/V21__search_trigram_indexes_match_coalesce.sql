-- V20's roost_contains() matches lower(coalesce(value, '')) LIKE '%token%'.
-- The V2 trigram indexes on title, location, and custom amenities are on
-- lower(title), lower(location), and lower(amenity) with no coalesce, so the
-- planner cannot use them for that expression. These indexes are on the
-- exact expression roost_contains() produces. building_name, description,
-- and nearby_facilities already had a matching coalesce index in V2.
--
-- The old indexes are left in place: dropping them is a separate decision
-- once EXPLAIN shows the new ones are being picked.

CREATE INDEX IF NOT EXISTS idx_properties_title_trgm_coalesce
    ON properties USING GIN (lower(coalesce(title, '')) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_properties_location_trgm_coalesce
    ON properties USING GIN (lower(coalesce(location, '')) gin_trgm_ops);
CREATE INDEX IF NOT EXISTS idx_property_custom_amenities_trgm_coalesce
    ON property_custom_amenities USING GIN (lower(coalesce(amenity, '')) gin_trgm_ops);
