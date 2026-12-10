package com.roost.repository;

import com.roost.testsupport.SharedPostgres;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Runs the V18 migration (columns that only Hibernate used to add) on a
 * brand-new database and on one where Hibernate had already added some of
 * them, which is what aws does with ddl-auto=update. Either way every column
 * must exist exactly once, and the foreign keys and unique rules must exist
 * once, not twice.
 */
class HibernateOnlyColumnsMigrationTest {

    private static final List<String> COLUMNS = List.of(
            "applications.employment_status", "applications.full_name",
            "applications.monthly_income", "applications.national_id",
            "community_checks.location_accurate", "community_checks.respondent_id",
            "listing_events.anonymous_id",
            "properties.country", "properties.verified", "properties.type",
            "properties.photo_rejection_reason", "properties.reminded_at",
            "property_reports.details", "property_reports.reported_by_id",
            "users.device_token");

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    private String createDatabase(String name) throws SQLException {
        try (Connection admin = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        return postgres.getJdbcUrl().replaceFirst("/[^/?]+(?=\\?|$)", "/" + name);
    }

    private void migrateTo(String url, String version) {
        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion(version))
                .load()
                .migrate();
    }

    private Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }

    private int count(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private int columnCount(Connection connection, String tableAndColumn) throws SQLException {
        String[] parts = tableAndColumn.split("\\.");
        return count(connection, "SELECT count(*) FROM information_schema.columns "
                + "WHERE table_schema = 'public' AND table_name = '" + parts[0]
                + "' AND column_name = '" + parts[1] + "'");
    }

    private int constraintCount(Connection connection, String table, String name) throws SQLException {
        return count(connection, "SELECT count(*) FROM pg_constraint "
                + "WHERE conrelid = '" + table + "'::regclass AND conname = '" + name + "'");
    }

    /** Foreign keys on one column; V1 already gave these tables other keys to users. */
    private int foreignKeysOnColumn(Connection connection, String table, String column) throws SQLException {
        return count(connection, "SELECT count(*) FROM pg_constraint c "
                + "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = ANY (c.conkey) "
                + "WHERE c.conrelid = '" + table + "'::regclass AND c.contype = 'f' "
                + "AND a.attname = '" + column + "'");
    }

    @Test
    @DisplayName("a brand-new database ends up with every column, key and index")
    void freshDatabase() throws SQLException {
        String url = createDatabase("hibernate_only_columns_fresh");
        migrateTo(url, "18");

        try (Connection connection = connect(url)) {
            for (String column : COLUMNS) {
                assertEquals(1, columnCount(connection, column), column);
            }
            assertEquals(1, foreignKeysOnColumn(connection, "community_checks", "respondent_id"));
            assertEquals(1, foreignKeysOnColumn(connection, "property_reports", "reported_by_id"));
            assertEquals(1, constraintCount(connection, "reviews", "ukj0xnnif189vr0rptd0yy3g2jh"));
            assertEquals(1, constraintCount(connection, "property_reports", "uk_property_reporter"));
            assertEquals(2, count(connection, "SELECT count(*) FROM pg_indexes WHERE tablename = 'listing_events' "
                    + "AND indexname IN ('idx_listing_events_property_created', 'idx_listing_events_created')"));
        }
    }

    @Test
    @DisplayName("columns and keys Hibernate already added are left alone, not added twice")
    void hibernateAddedThemFirst() throws SQLException {
        String url = createDatabase("hibernate_only_columns_existing");
        migrateTo(url, "17");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE applications ADD COLUMN full_name VARCHAR(255) NOT NULL");
            statement.execute("ALTER TABLE properties ADD COLUMN verified BOOLEAN");
            statement.execute("ALTER TABLE property_reports ADD COLUMN reported_by_id BIGINT NOT NULL");
            statement.execute("ALTER TABLE property_reports ADD CONSTRAINT fkfvnhda3eq8y1xvym5ufvkkr53 "
                    + "FOREIGN KEY (reported_by_id) REFERENCES users (id)");
            statement.execute("ALTER TABLE property_reports ADD CONSTRAINT uk_property_reporter "
                    + "UNIQUE (property_id, reported_by_id)");
        }

        migrateTo(url, "18");

        try (Connection connection = connect(url)) {
            for (String column : COLUMNS) {
                assertEquals(1, columnCount(connection, column), column);
            }
            assertEquals(1, foreignKeysOnColumn(connection, "property_reports", "reported_by_id"));
            assertEquals(1, constraintCount(connection, "property_reports", "uk_property_reporter"));
        }
    }
}
