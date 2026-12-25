package com.roost.service;

/**
 * The small amount of geometry the road lookup needs: the distance from a
 * point to a straight stretch of road, and how to label a road.
 *
 * <p>Distances use a flat projection centred on the point, which is accurate to
 * well under a metre over the few kilometres involved here.
 */
final class RoadGeometry {

    /** Metres per degree of latitude, consistent with the haversine used elsewhere (earth radius 6,371 km). */
    static final double METERS_PER_DEGREE = Math.toRadians(1) * 6_371_000.0;

    private RoadGeometry() {
    }

    /** The closest point on a segment to a point, and how far away it is. */
    record Closest(double distanceMeters, double latitude, double longitude) {
    }

    /**
     * The point on the segment from A to B that is closest to the origin point,
     * with the distance to it. The segment is a stretch, not an infinite line,
     * so past either end the answer is that end.
     */
    static Closest closestPoint(double originLat, double originLng,
                                double aLat, double aLng, double bLat, double bLng) {
        // Longitude degrees shrink towards the poles; keep the factor away from zero.
        double cos = Math.max(Math.cos(Math.toRadians(originLat)), 0.01);
        double ax = (aLng - originLng) * cos * METERS_PER_DEGREE;
        double ay = (aLat - originLat) * METERS_PER_DEGREE;
        double bx = (bLng - originLng) * cos * METERS_PER_DEGREE;
        double by = (bLat - originLat) * METERS_PER_DEGREE;

        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        double t = 0;
        if (lengthSquared > 0) {
            // Where the origin (0, 0) projects onto the segment, kept between its ends.
            t = Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lengthSquared));
        }
        double px = ax + t * dx;
        double py = ay + t * dy;
        return new Closest(
                Math.hypot(px, py),
                originLat + py / METERS_PER_DEGREE,
                originLng + px / (METERS_PER_DEGREE * cos));
    }

    /**
     * A road's label: its name with its reference number in brackets, for
     * example "Thika Road (A2)". Either alone when the other is missing, and
     * the name alone when it already contains the reference.
     */
    static String label(String name, String ref) {
        String n = blankToNull(name);
        String r = blankToNull(ref);
        if (n != null && r != null) {
            return n.toLowerCase().contains(r.toLowerCase()) ? n : n + " (" + r + ")";
        }
        if (n != null) {
            return n;
        }
        return r != null ? r : "Major road";
    }

    private static String blankToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
