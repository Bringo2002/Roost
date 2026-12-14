package com.roost.testsupport;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The copies handed out by {@link MigratedDatabases} must behave like a
 * database migrated step by step. V9 is used as the marker: it created the
 * {@code user_blocks} table.
 */
class MigratedDatabasesTest {

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }

    private static boolean tableExists(String url, String table) throws SQLException {
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT to_regclass('public." + table + "') IS NOT NULL")) {
            rs.next();
            return rs.getBoolean(1);
        }
    }

    private static int userCount(String url) throws SQLException {
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT count(*) FROM users")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    @DisplayName("a copy with no version has every migration applied")
    void latestCopyHasEveryMigration() throws Exception {
        assertTrue(tableExists(MigratedDatabases.create("mdb_latest"), "user_blocks"));
    }

    @Test
    @DisplayName("a copy for a version stops at that version")
    void versionCopyStopsAtThatVersion() throws Exception {
        assertFalse(tableExists(MigratedDatabases.create("mdb_v8", "8"), "user_blocks"));
        assertTrue(tableExists(MigratedDatabases.create("mdb_v9", "9"), "user_blocks"));
    }

    @Test
    @DisplayName("changes in one copy are not visible in another")
    void copiesAreIndependent() throws Exception {
        String first = MigratedDatabases.create("mdb_first");
        String second = MigratedDatabases.create("mdb_second");
        try (Connection connection = connect(first);
             Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO users (name, email, role) VALUES ('a', 'a@example.com', 'TENANT')");
        }

        assertEquals(1, userCount(first));
        assertEquals(0, userCount(second));
    }

    @Test
    @DisplayName("a copy can be migrated further, as a step-by-step database can")
    void copyCanBeMigratedFurther() throws Exception {
        String url = MigratedDatabases.create("mdb_further", "8");
        assertFalse(tableExists(url, "user_blocks"));

        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();

        assertTrue(tableExists(url, "user_blocks"));
    }
}
