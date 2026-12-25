package com.roost.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Reads {@code major_road_segment} (see migration V11 and the roads import
 * runbook) with plain SQL.
 *
 * <p>The query returns the segments whose bounding box touches a box around the
 * point, using the table's indexes; the exact distance to each is then worked out
 * here and the nearest kept. Only that country's rows are searched, so a country
 * whose roads have not been loaded simply has no road.
 */
@Service
public class JdbcMajorRoadFinder implements MajorRoadFinder {

    private static final Pattern COUNTRY = Pattern.compile("^[A-Za-z]{2}$");
    /** Metres per degree of latitude, for sizing the search box only. */
    private static final double BOX_METERS_PER_DEGREE = 111_320.0;

    private static final String SQL = """
            SELECT name, ref, road_class, start_lat, start_lng, end_lat, end_lng
            FROM major_road_segment
            WHERE country_code = CAST(? AS CHAR(2))
              AND min_lat <= ? AND max_lat >= ?
              AND min_lng <= ? AND max_lng >= ?
            """;

    private final JdbcTemplate jdbc;

    public JdbcMajorRoadFinder(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<NearestRoad> nearest(String countryCode, double latitude, double longitude, int radiusMeters) {
        if (countryCode == null || !COUNTRY.matcher(countryCode).matches()
                || !Double.isFinite(latitude) || !Double.isFinite(longitude) || radiusMeters <= 0) {
            return Optional.empty();
        }
        double dLat = radiusMeters / BOX_METERS_PER_DEGREE;
        double cos = Math.max(Math.cos(Math.toRadians(latitude)), 0.01);
        double dLng = radiusMeters / (BOX_METERS_PER_DEGREE * cos);

        ResultSetExtractor<Optional<NearestRoad>> pickNearest = rs -> {
            NearestRoad best = null;
            while (rs.next()) {
                RoadGeometry.Closest closest = RoadGeometry.closestPoint(latitude, longitude,
                        rs.getDouble("start_lat"), rs.getDouble("start_lng"),
                        rs.getDouble("end_lat"), rs.getDouble("end_lng"));
                if (closest.distanceMeters() > radiusMeters) {
                    continue; // the box's corners reach past the radius
                }
                if (best == null || closest.distanceMeters() < best.distanceMeters()) {
                    best = new NearestRoad(
                            RoadGeometry.label(rs.getString("name"), rs.getString("ref")),
                            rs.getString("road_class"),
                            closest.distanceMeters(), closest.latitude(), closest.longitude());
                }
            }
            return Optional.ofNullable(best);
        };

        return jdbc.query(SQL, pickNearest,
                countryCode.toUpperCase(Locale.ROOT),
                latitude + dLat, latitude - dLat,
                longitude + dLng, longitude - dLng);
    }
}
