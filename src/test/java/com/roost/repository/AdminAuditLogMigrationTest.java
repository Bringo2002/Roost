package com.roost.repository;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the V15 migration against a real PostgreSQL and checks the guarantees
 * the admin audit log depends on: rows can be written, rows can never be
 * changed or removed, malformed vocabulary is refused, and a row can describe
 * a record that has since been deleted.
 */
@Testcontainers
class AdminAuditLogMigrationTest {

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    private long adminId;
    private String url;

    private Connection connect() throws SQLException {
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }

    /** Fresh database migrated up to V15, with one admin user to act as the actor. */
    private void migratedDatabase(String name) throws SQLException {
        try (Connection admin = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + name);
        }
        url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(?=\\?|$)", "/" + name);
        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .target(MigrationVersion.fromVersion("15"))
                .load()
                .migrate();
        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "INSERT INTO users (name, email, role) "
                             + "VALUES ('Root Admin', 'admin@example.com', 'ADMIN') RETURNING id")) {
            rs.next();
            adminId = rs.getLong(1);
        }
    }

    private void insert(String action, String targetType, Long targetId) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO admin_audit_log "
                    + "(actor_id, actor_email, action, target_type, target_id) VALUES ("
                    + adminId + ", 'admin@example.com', '" + action + "', '" + targetType + "', "
                    + (targetId == null ? "NULL" : targetId.toString()) + ")");
        }
    }

    private void execute(String sql) throws SQLException {
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    @Test
    @DisplayName("a well-formed audit row with before and after state is accepted")
    void acceptsAWellFormedRow() throws Exception {
        migratedDatabase("audit_accepts");

        execute("INSERT INTO admin_audit_log (actor_id, actor_email, action, target_type, target_id, "
                + "reason, before_state, after_state, ip_address) VALUES (" + adminId
                + ", 'admin@example.com', 'USER_DISABLED', 'USER', 42, 'spam', "
                + "'{\"enabled\":true}', '{\"enabled\":false}', '203.0.113.9')");

        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT after_state->>'enabled', created_at IS NOT NULL FROM admin_audit_log")) {
            assertTrue(rs.next());
            assertEquals("false", rs.getString(1));
            assertTrue(rs.getBoolean(2));
        }
    }

    @Test
    @DisplayName("rows cannot be updated, deleted or truncated")
    void tableIsAppendOnly() throws Exception {
        migratedDatabase("audit_append_only");
        insert("USER_DISABLED", "USER", 42L);

        for (String sql : new String[] {
                "UPDATE admin_audit_log SET reason = 'edited'",
                "DELETE FROM admin_audit_log",
                "TRUNCATE admin_audit_log"}) {
            SQLException error = assertThrows(SQLException.class, () -> execute(sql), sql);
            assertTrue(error.getMessage().contains("append-only"), sql + " -> " + error.getMessage());
        }
    }

    @Test
    @DisplayName("an action or target type outside the allowed format is refused")
    void rejectsMalformedVocabulary() throws Exception {
        migratedDatabase("audit_vocabulary");

        SQLException action = assertThrows(SQLException.class,
                () -> insert("user_disabled", "USER", 1L));
        assertTrue(action.getMessage().contains("ck_admin_audit_log_action"));

        SQLException target = assertThrows(SQLException.class,
                () -> insert("USER_DISABLED", "user", 1L));
        assertTrue(target.getMessage().contains("ck_admin_audit_log_target_type"));
    }

    @Test
    @DisplayName("an unknown or missing actor is refused")
    void requiresARealActor() throws Exception {
        migratedDatabase("audit_actor");

        SQLException unknown = assertThrows(SQLException.class, () -> execute(
                "INSERT INTO admin_audit_log (actor_id, actor_email, action, target_type) "
                        + "VALUES (999999, 'a@b.c', 'USER_DISABLED', 'USER')"));
        assertTrue(unknown.getMessage().contains("foreign key"));

        SQLException missing = assertThrows(SQLException.class, () -> execute(
                "INSERT INTO admin_audit_log (actor_id, actor_email, action, target_type) "
                        + "VALUES (NULL, 'a@b.c', 'USER_DISABLED', 'USER')"));
        assertTrue(missing.getMessage().contains("null value"));
    }

    @Test
    @DisplayName("a row can describe a record that no longer exists")
    void targetDoesNotNeedToExist() throws Exception {
        migratedDatabase("audit_target");

        insert("LISTING_DELETED", "PROPERTY", 123456789L);

        try (Connection connection = connect();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT count(*) FROM admin_audit_log")) {
            rs.next();
            assertEquals(1, rs.getInt(1));
        }
    }
}
