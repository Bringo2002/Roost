package com.roost.repository;

/**
 * JPQL fragments for geographic distance, shared by the queries that sort or
 * filter listings by how far they are from a point.
 *
 * <p>The distance is the haversine formula, not the spherical law of cosines
 * ({@code acos(cos*cos*cos + sin*sin)}) the queries used to carry. The
 * cosines form takes the {@code acos} of a value that is exactly 1 for two
 * identical points, and floating-point rounding makes it land a hair above 1
 * for a good share of coordinates (about 6% of those around Nairobi). Postgres
 * answers {@code acos(1.0000000000000002)} with "input is out of range", so a
 * search from the exact spot a listing is pinned would fail the whole request.
 *
 * <p>Haversine has no such edge: its square root is of a sum of squares and a
 * product of non-negative cosines, so it is never negative, and for identical
 * points it is exactly 0. It is also the more accurate of the two for the
 * short distances a rental search is about.
 *
 * <p>The fragment reads the listing's {@code p.latitude}/{@code p.longitude}
 * and the named parameters {@code :lat}/{@code :lng}, and evaluates to
 * kilometres.
 */
final class GeoSql {

    private GeoSql() {}

    private static final String HALF_DLAT = "((radians(p.latitude) - radians(:lat)) / 2)";
    private static final String HALF_DLNG = "((radians(p.longitude) - radians(:lng)) / 2)";

    /** Great-circle distance in km from (:lat, :lng) to the listing {@code p}. */
    static final String DISTANCE_KM =
            "(2 * 6371 * asin(sqrt("
                    + "sin" + HALF_DLAT + " * sin" + HALF_DLAT + " + "
                    + "cos(radians(:lat)) * cos(radians(p.latitude)) * "
                    + "sin" + HALF_DLNG + " * sin" + HALF_DLNG
                    + ")))";
}
