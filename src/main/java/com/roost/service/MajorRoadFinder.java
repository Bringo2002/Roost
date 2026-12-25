package com.roost.service;

import java.util.Optional;

/**
 * Finds the nearest major road (motorway, trunk or primary) to a point, from
 * the roads loaded into {@code major_road_segment}.
 *
 * <p>The answer is a straight-line distance to the road, not a route: a house
 * behind a river or a long estate lane can be much further by road.
 */
public interface MajorRoadFinder {

    /**
     * The nearest major road found for a point.
     *
     * @param label          the road's name and reference number, for example "Thika Road (A2)"
     * @param roadClass      motorway, trunk or primary
     * @param distanceMeters the straight-line distance from the point to the road
     * @param latitude       the closest point on the road
     * @param longitude      the closest point on the road
     */
    record NearestRoad(String label, String roadClass, double distanceMeters, double latitude, double longitude) {
    }

    /**
     * @param countryCode  the listing's country (ISO 3166-1 alpha-2); only that country's roads are searched
     * @param latitude     the point
     * @param longitude    the point
     * @param radiusMeters how far out to look
     * @return the nearest road within the radius, or empty when there is none, the country has no roads
     *         loaded, or the country code is missing or not valid
     * @throws RuntimeException when the roads could not be read (a database failure), which is not the same as
     *                          "no road nearby" and must not be stored as if it were
     */
    Optional<NearestRoad> nearest(String countryCode, double latitude, double longitude, int radiusMeters);
}
