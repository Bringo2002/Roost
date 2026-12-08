package com.roost.service;

import java.util.List;

/**
 * Finds named places of one kind (a hospital, a shopping mall) around a
 * point. An interface so the provider can be swapped (a self-hosted copy of
 * the map data, a paid service) without touching the callers.
 */
public interface PlaceFinder {

    /** The kinds of place that can be searched for. */
    enum PlaceKind {
        HOSPITAL,
        MALL,
        SUPERMARKET,
        PHARMACY,
        SCHOOL;

        /**
         * Whether a map feature carrying this tag is really this kind of
         * place. Searches also match names, so without this check an area
         * called "Supermarket Plaza" (a commercial zone, not a shop) would be
         * taken for a supermarket.
         *
         * @param key   the map tag's key, for example {@code shop}
         * @param value the tag's value, for example {@code supermarket}
         */
        public boolean accepts(String key, String value) {
            if (key == null || value == null) {
                return false;
            }
            return switch (this) {
                case HOSPITAL -> key.equals("amenity") && value.equals("hospital");
                case MALL -> (key.equals("shop") && value.equals("mall"))
                        || (key.equals("amenity") && value.equals("marketplace"));
                case SUPERMARKET -> key.equals("shop") && value.equals("supermarket");
                case PHARMACY -> key.equals("amenity") && value.equals("pharmacy");
                case SCHOOL -> key.equals("amenity") && value.equals("school");
            };
        }
    }

    /**
     * A named place the provider found.
     *
     * @param name      the place's name
     * @param latitude  where it is
     * @param longitude where it is
     * @param osmKey    the map tag's key (for example {@code shop}), or null when not known
     * @param osmValue  the map tag's value (for example {@code supermarket}), or null when not known
     */
    record FoundPlace(String name, double latitude, double longitude, String osmKey, String osmValue) {

        /** A place whose map tag is not known. */
        public FoundPlace(String name, double latitude, double longitude) {
            this(name, latitude, longitude, null, null);
        }
    }

    /**
     * @param kind         what to look for
     * @param latitude     the centre of the search
     * @param longitude    the centre of the search
     * @param radiusMeters how far out to look; results may include places a
     *                     little beyond this (the search area is a box), so
     *                     callers needing a hard limit measure distances
     * @return the places found, in no particular order; empty when there are
     *         none
     * @throws GeocodingUnavailableException when the lookup could not be
     *                                       completed, which is not the same
     *                                       as "nothing nearby"
     */
    List<FoundPlace> findNear(PlaceKind kind, double latitude, double longitude, int radiusMeters)
            throws GeocodingUnavailableException;
}
