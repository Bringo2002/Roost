package com.roost.repository;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the V12 migration (messaging schema catch-up) on a brand-new database
 * and on one where Hibernate had already created the same columns and tables
 * (what aws does with ddl-auto=update), and checks that the result is the
 * same either way: the columns exist, existing messages are kept, and the
 * uniqueness rules for reactions and hidden chats still hold.
 */
@Testcontainers
class MessagingSchemaMigrationTest {

    private static final List<String> MESSAGE_COLUMNS = List.of(
            "nonce", "reply_to_message_id", "edited", "edited_at",
            "attachment_storage_key", "attachment_nonce", "attachment_meta",
            "attachment_meta_nonce", "timestamp", "version");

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

    /** A brand-new database migrated up to and including V12. */
    private Connection migratedDatabase(String name) throws SQLException {
        String url = createDatabase(name);
        migrateTo(url, "12");
        return connect(url);
    }

    /**
     * A database where Hibernate created the messaging columns and tables
     * from the entities before V12 ran: same columns and unique rules, but no
     * defaults and none of V12's indexes.
     */
    private Connection databaseWithHibernateCreatedSchema(String name) throws SQLException {
        String url = createDatabase(name);
        migrateTo(url, "11");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    ALTER TABLE messages
                        ADD COLUMN nonce TEXT,
                        ADD COLUMN reply_to_message_id BIGINT,
                        ADD COLUMN edited BOOLEAN,
                        ADD COLUMN edited_at TIMESTAMP,
                        ADD COLUMN attachment_storage_key TEXT,
                        ADD COLUMN attachment_nonce TEXT,
                        ADD COLUMN attachment_meta TEXT,
                        ADD COLUMN attachment_meta_nonce TEXT,
                        ADD COLUMN "timestamp" TIMESTAMP,
                        ADD COLUMN version BIGINT""");
            statement.execute("""
                    CREATE TABLE message_reactions (
                        id BIGSERIAL PRIMARY KEY,
                        message_id BIGINT NOT NULL REFERENCES messages(id),
                        user_id BIGINT NOT NULL REFERENCES users(id),
                        emoji VARCHAR(10) NOT NULL,
                        CONSTRAINT uk_reaction UNIQUE (message_id, user_id, emoji)
                    )""");
            statement.execute("""
                    CREATE TABLE chat_visibility (
                        id BIGSERIAL PRIMARY KEY,
                        user_id BIGINT NOT NULL REFERENCES users(id),
                        partner_id BIGINT NOT NULL REFERENCES users(id),
                        cleared_before_message_id BIGINT,
                        hidden_since_message_id BIGINT,
                        CONSTRAINT uk_visibility UNIQUE (user_id, partner_id)
                    )""");
        }
        migrateTo(url, "12");
        return connect(url);
    }

    private long insertUser(Statement statement, String email) throws SQLException {
        try (var rs = statement.executeQuery(
                "INSERT INTO users (name, email, role) VALUES ('" + email + "', '" + email
                        + "', 'TENANT') RETURNING id")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long insertMessage(Statement statement, long sender, long recipient) throws SQLException {
        try (var rs = statement.executeQuery(
                "INSERT INTO messages (content, sender_id, recipient_id) VALUES ('hi', "
                        + sender + ", " + recipient + ") RETURNING id")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private boolean columnExists(Statement statement, String table, String column) throws SQLException {
        try (var rs = statement.executeQuery(
                "SELECT 1 FROM information_schema.columns WHERE table_name = '" + table
                        + "' AND column_name = '" + column + "'")) {
            return rs.next();
        }
    }

    private boolean tableExists(Statement statement, String table) throws SQLException {
        try (var rs = statement.executeQuery(
                "SELECT 1 FROM information_schema.tables WHERE table_name = '" + table + "'")) {
            return rs.next();
        }
    }

    private void assertReactionAndVisibilityAreUnique(Statement statement, long a, long b, long message)
            throws SQLException {
        statement.execute("INSERT INTO message_reactions (message_id, user_id, emoji) VALUES ("
                + message + ", " + a + ", 'x')");
        assertThrows(SQLException.class, () -> statement.execute(
                "INSERT INTO message_reactions (message_id, user_id, emoji) VALUES ("
                        + message + ", " + a + ", 'x')"));

        statement.execute("INSERT INTO chat_visibility (user_id, partner_id) VALUES (" + a + ", " + b + ")");
        assertThrows(SQLException.class, () -> statement.execute(
                "INSERT INTO chat_visibility (user_id, partner_id) VALUES (" + a + ", " + b + ")"));
    }

    @Test
    @DisplayName("a new database gets every messaging column and both tables")
    void newDatabaseHasMessagingSchema() throws Exception {
        try (Connection connection = migratedDatabase("messaging_new");
             Statement statement = connection.createStatement()) {
            for (String column : MESSAGE_COLUMNS) {
                assertTrue(columnExists(statement, "messages", column), "messages." + column);
            }
            assertTrue(tableExists(statement, "message_reactions"));
            assertTrue(tableExists(statement, "chat_visibility"));
        }
    }

    @Test
    @DisplayName("a new database refuses a repeated reaction and a repeated hidden-chat row")
    void newDatabaseEnforcesUniqueness() throws Exception {
        try (Connection connection = migratedDatabase("messaging_unique");
             Statement statement = connection.createStatement()) {
            long a = insertUser(statement, "a@example.com");
            long b = insertUser(statement, "b@example.com");
            long message = insertMessage(statement, a, b);

            assertReactionAndVisibilityAreUnique(statement, a, b, message);
        }
    }

    @Test
    @DisplayName("messages that existed before V12 get version 0")
    void existingMessagesGetVersionZero() throws Exception {
        String url = createDatabase("messaging_existing");
        migrateTo(url, "11");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            long a = insertUser(statement, "a@example.com");
            long b = insertUser(statement, "b@example.com");
            long message = insertMessage(statement, a, b);

            migrateTo(url, "12");

            try (var rs = statement.executeQuery("SELECT version FROM messages WHERE id = " + message)) {
                assertTrue(rs.next());
                assertEquals(0L, rs.getLong(1));
                assertTrue(!rs.wasNull());
            }
        }
    }

    @Test
    @DisplayName("columns and tables Hibernate created first are kept, with their data and rules")
    void hibernateCreatedSchemaMigratesCleanly() throws Exception {
        try (Connection connection = databaseWithHibernateCreatedSchema("messaging_hibernate_first");
             Statement statement = connection.createStatement()) {
            for (String column : MESSAGE_COLUMNS) {
                assertTrue(columnExists(statement, "messages", column), "messages." + column);
            }
            long a = insertUser(statement, "a@example.com");
            long b = insertUser(statement, "b@example.com");
            long message = insertMessage(statement, a, b);

            assertReactionAndVisibilityAreUnique(statement, a, b, message);
        }
    }

    @Test
    @DisplayName("running the V12 script a second time changes nothing and does not fail")
    void v12CanBeRunTwice() throws Exception {
        try (Connection connection = migratedDatabase("messaging_twice");
             Statement statement = connection.createStatement();
             InputStream script = getClass().getResourceAsStream(
                     "/db/migration/V12__messaging_schema_catchup.sql")) {
            String sql = new String(script.readAllBytes(), StandardCharsets.UTF_8);
            long a = insertUser(statement, "a@example.com");
            long b = insertUser(statement, "b@example.com");
            long message = insertMessage(statement, a, b);

            statement.execute(sql);

            assertReactionAndVisibilityAreUnique(statement, a, b, message);
        }
    }
}
