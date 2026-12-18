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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Runs V19 (the listing request key) on a brand-new database and on one where
 * Hibernate had already added the column, which is what aws does with
 * ddl-auto=update, and checks the rule it exists for: one listing per owner
 * and key, with no limit on listings that have no key.
 */
class ListingClientRequestIdMigrationTest {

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

    private long insertUser(Connection connection, String email) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO users (name, email) VALUES ('owner', '" + email + "')");
        }
        return count(connection, "SELECT id FROM users WHERE email = '" + email + "'");
    }

    private void insertListing(Connection connection, long ownerId, String key) throws SQLException {
        String value = key == null ? "NULL" : "'" + key + "'";
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO properties (title, owner_id, client_request_id) VALUES ('t', "
                    + ownerId + ", " + value + ")");
        }
    }

    private void assertKeyRules(String url) throws SQLException {
        try (Connection connection = connect(url)) {
            assertEquals(1, count(connection, "SELECT count(*) FROM information_schema.columns "
                    + "WHERE table_name = 'properties' AND column_name = 'client_request_id'"));

            long first = insertUser(connection, "a@example.com");
            long second = insertUser(connection, "b@example.com");

            insertListing(connection, first, "key-1");
            // The same key from another owner is a different listing.
            insertListing(connection, second, "key-1");
            // Listings without a key are not constrained.
            insertListing(connection, first, null);
            insertListing(connection, first, null);

            assertThrows(SQLException.class, () -> insertListing(connection, first, "key-1"));
        }
    }

    @Test
    @DisplayName("a brand-new database enforces one listing per owner and key")
    void freshDatabase() throws SQLException {
        String url = createDatabase("listing_request_id_fresh");
        migrateTo(url, "19");

        assertKeyRules(url);
    }

    @Test
    @DisplayName("a column Hibernate already added is left alone, and the rule is still added")
    void hibernateAddedTheColumnFirst() throws SQLException {
        String url = createDatabase("listing_request_id_existing");
        migrateTo(url, "18");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("ALTER TABLE properties ADD COLUMN client_request_id VARCHAR(64)");
        }

        migrateTo(url, "19");

        assertKeyRules(url);
    }
}
