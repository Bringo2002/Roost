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
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the V14 migration, which drops the duplicate index V12 put on
 * chat_visibility (user_id, partner_id), and checks that the unique rule on
 * that pair, and the index behind it, are still there afterwards.
 */
@Testcontainers
class ChatVisibilityIndexMigrationTest {

    private static final String DUPLICATE_INDEX = "idx_chat_visibility_user_partner";

    @Container
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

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

    private int indexesOnUserAndPartner(Statement statement) throws SQLException {
        try (var rs = statement.executeQuery(
                "SELECT count(*) FROM pg_indexes WHERE tablename = 'chat_visibility' "
                        + "AND indexdef LIKE '%(user_id, partner_id)%'")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private boolean duplicateIndexExists(Statement statement) throws SQLException {
        try (var rs = statement.executeQuery(
                "SELECT 1 FROM pg_indexes WHERE indexname = '" + DUPLICATE_INDEX + "'")) {
            return rs.next();
        }
    }

    private long insertUser(Statement statement, String email) throws SQLException {
        try (var rs = statement.executeQuery(
                "INSERT INTO users (name, email, role) VALUES ('" + email + "', '" + email
                        + "', 'TENANT') RETURNING id")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private void assertPairIsUnique(Statement statement) throws SQLException {
        long a = insertUser(statement, "a@example.com");
        long b = insertUser(statement, "b@example.com");
        statement.execute("INSERT INTO chat_visibility (user_id, partner_id) VALUES (" + a + ", " + b + ")");
        assertThrows(SQLException.class, () -> statement.execute(
                "INSERT INTO chat_visibility (user_id, partner_id) VALUES (" + a + ", " + b + ")"));
    }

    @Test
    @DisplayName("V14 removes the second index on (user_id, partner_id) and keeps the unique rule")
    void duplicateIndexIsDropped() throws Exception {
        String url = createDatabase("visibility_index_new");
        migrateTo(url, "12");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            assertEquals(2, indexesOnUserAndPartner(statement), "before V14");

            migrateTo(url, "14");

            assertEquals(1, indexesOnUserAndPartner(statement), "after V14");
            assertTrue(!duplicateIndexExists(statement));
            assertPairIsUnique(statement);
        }
    }

    @Test
    @DisplayName("a table Hibernate created first also ends up with one index and the unique rule")
    void hibernateCreatedTableEndsUpWithOneIndex() throws Exception {
        String url = createDatabase("visibility_index_hibernate");
        migrateTo(url, "11");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE chat_visibility (
                        id BIGSERIAL PRIMARY KEY,
                        user_id BIGINT NOT NULL REFERENCES users(id),
                        partner_id BIGINT NOT NULL REFERENCES users(id),
                        cleared_before_message_id BIGINT,
                        hidden_since_message_id BIGINT,
                        CONSTRAINT uk_visibility UNIQUE (user_id, partner_id)
                    )""");

            migrateTo(url, "14");

            assertEquals(1, indexesOnUserAndPartner(statement));
            assertTrue(!duplicateIndexExists(statement));
            assertPairIsUnique(statement);
        }
    }

    @Test
    @DisplayName("without a unique constraint on the pair, the lookup index is kept")
    void indexIsKeptWhenNoUniqueConstraintExists() throws Exception {
        String url = createDatabase("visibility_index_no_unique");
        migrateTo(url, "11");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE chat_visibility (
                        id BIGSERIAL PRIMARY KEY,
                        user_id BIGINT NOT NULL REFERENCES users(id),
                        partner_id BIGINT NOT NULL REFERENCES users(id),
                        cleared_before_message_id BIGINT,
                        hidden_since_message_id BIGINT
                    )""");

            migrateTo(url, "14");

            assertTrue(duplicateIndexExists(statement));
        }
    }
}
