package com.roost.service;

import com.roost.service.MajorRoadFinder.NearestRoad;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs {@link JdbcMajorRoadFinder} against a real Postgres built from the
 * migrations, so the SQL itself is checked (the CHAR(2) country column, the
 * bounding-box indexes). The roads are made up; the expected distances were
 * worked out independently with the same flat projection.
 */
@Testcontainers
class JdbcMajorRoadFinderTest {

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    private static final AtomicInteger DATABASES = new AtomicInteger();

    private static final double LAT = -1.2540;
    private static final double LNG = 36.8350;

    private JdbcTemplate migratedDatabase() throws SQLException {
        String name = "road_finder_" + DATABASES.incrementAndGet();
        try (Connection admin = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(?=\\?|$)", "/" + name);
        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
        return new JdbcTemplate(new DriverManagerDataSource(url, postgres.getUsername(), postgres.getPassword()));
    }

    private static void segment(JdbcTemplate jdbc, String country, long way, String name, String ref, String roadClass,
                                double aLat, double aLng, double bLat, double bLng) {
        jdbc.update("INSERT INTO major_road_segment (country_code, osm_way_id, name, ref, road_class, "
                        + "start_lat, start_lng, end_lat, end_lng, min_lat, max_lat, min_lng, max_lng) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                country, way, name, ref, roadClass, aLat, aLng, bLat, bLng,
                Math.min(aLat, bLat), Math.max(aLat, bLat), Math.min(aLng, bLng), Math.max(aLng, bLng));
    }

    private static void thikaRoad(JdbcTemplate jdbc, String country) {
        segment(jdbc, country, 1, "Thika Road", "A2", "trunk", -1.2540, 36.8400, -1.2540, 36.8500);
    }

    @Test
    @DisplayName("finds the road with its label, class, distance and closest point")
    void findsTheRoad() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "KE");

        NearestRoad road = new JdbcMajorRoadFinder(jdbc).nearest("KE", LAT, LNG, 5_000).orElseThrow();

        assertEquals("Thika Road (A2)", road.label());
        assertEquals("trunk", road.roadClass());
        assertEquals(555.84, road.distanceMeters(), 0.5);
        assertEquals(-1.254, road.latitude(), 1e-5);
        assertEquals(36.84, road.longitude(), 1e-5);
    }

    @Test
    @DisplayName("picks the nearest of several roads")
    void picksTheNearest() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "KE");
        segment(jdbc, "KE", 2, "Kiambu Road", "B32", "trunk", -1.2500, 36.8300, -1.2500, 36.8340);

        NearestRoad road = new JdbcMajorRoadFinder(jdbc).nearest("KE", LAT, LNG, 5_000).orElseThrow();

        assertEquals("Kiambu Road (B32)", road.label());
        assertEquals(458.46, road.distanceMeters(), 0.5);
    }

    @Test
    @DisplayName("finds a long segment that passes the point with both its ends outside the search area")
    void findsALongSegment() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        segment(jdbc, "KE", 3, "Outer Ring Road", null, "primary", -1.2560, 36.70, -1.2560, 36.95);

        NearestRoad road = new JdbcMajorRoadFinder(jdbc).nearest("KE", LAT, LNG, 5_000).orElseThrow();

        assertEquals("Outer Ring Road", road.label());
        assertEquals(222.39, road.distanceMeters(), 0.5);
        assertEquals(36.835, road.longitude(), 1e-5);
    }

    @Test
    @DisplayName("only the listing's own country is searched")
    void ignoresOtherCountries() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "UG");

        assertEquals(Optional.empty(), new JdbcMajorRoadFinder(jdbc).nearest("KE", LAT, LNG, 5_000));
        assertTrue(new JdbcMajorRoadFinder(jdbc).nearest("UG", LAT, LNG, 5_000).isPresent());
    }

    @Test
    @DisplayName("a road beyond the radius is not returned")
    void ignoresRoadsBeyondTheRadius() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "KE"); // 556 m away
        segment(jdbc, "KE", 4, "Far Road", "A9", "trunk", -1.3080, 36.8350, -1.3080, 36.8450); // about 6 km away

        JdbcMajorRoadFinder finder = new JdbcMajorRoadFinder(jdbc);

        assertEquals("Thika Road (A2)", finder.nearest("KE", LAT, LNG, 5_000).orElseThrow().label());
        assertEquals(Optional.empty(), finder.nearest("KE", LAT, LNG, 400));
    }

    @Test
    @DisplayName("a road with only a reference number is labelled with it")
    void referenceOnlyLabel() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        segment(jdbc, "KE", 5, null, "A104", "primary", -1.2540, 36.8400, -1.2540, 36.8500);

        assertEquals("A104", new JdbcMajorRoadFinder(jdbc).nearest("KE", LAT, LNG, 5_000).orElseThrow().label());
    }

    @Test
    @DisplayName("a lower-case country code works")
    void lowerCaseCountry() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "KE");

        assertTrue(new JdbcMajorRoadFinder(jdbc).nearest("ke", LAT, LNG, 5_000).isPresent());
    }

    @Test
    @DisplayName("a missing or invalid country gives no road and no error")
    void badCountryGivesNothing() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        thikaRoad(jdbc, "KE");
        JdbcMajorRoadFinder finder = new JdbcMajorRoadFinder(jdbc);

        for (String country : new String[]{null, "", "K", "KEN", "K1", "K E"}) {
            assertEquals(Optional.empty(), finder.nearest(country, LAT, LNG, 5_000), String.valueOf(country));
        }
    }

    @Test
    @DisplayName("an unloaded country, or a point that is not a position, gives no road")
    void nothingToFind() throws Exception {
        JdbcTemplate jdbc = migratedDatabase();
        JdbcMajorRoadFinder finder = new JdbcMajorRoadFinder(jdbc);

        assertEquals(Optional.empty(), finder.nearest("KE", LAT, LNG, 5_000));
        assertEquals(Optional.empty(), finder.nearest("KE", Double.NaN, LNG, 5_000));
        assertEquals(Optional.empty(), finder.nearest("KE", LAT, LNG, 0));
    }
}
