package com.roost.repository;

import com.roost.testsupport.MigratedDatabases;
import com.roost.testsupport.SharedPostgres;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules V24 makes the database enforce, and that it tolerates Hibernate. */
class OrganisationMigrationTest {

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    private static Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }

    private static long insertedId(Statement statement, String sql) throws SQLException {
        try (ResultSet rs = statement.executeQuery(sql + " RETURNING id")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void assertRulesHold(Statement statement) throws SQLException {
        long user = insertedId(statement,
                "INSERT INTO users (name, email, role) VALUES ('a', 'a@example.com', 'TENANT')");
        long org = insertedId(statement,
                "INSERT INTO organisation (legal_name, status, created_by, created_at) VALUES ('Acme', 'DRAFT', "
                        + user + ", now())");
        String member = "INSERT INTO organisation_membership "
                + "(organisation_id, user_id, role, status, created_at) VALUES (" + org + ", " + user + ", ";

        assertThrows(SQLException.class, () -> statement.execute(
                "UPDATE organisation SET status = 'APPROVED'"));
        assertThrows(SQLException.class, () -> statement.execute(member + "'OWNER', 'ACTIVE', now())"));
        assertThrows(SQLException.class, () -> statement.execute(member + "'STAFF', 'GONE', now())"));
        statement.execute(member + "'ORG_ADMIN', 'ACTIVE', now())");
        assertThrows(SQLException.class, () -> statement.execute(member + "'STAFF', 'SUSPENDED', now())"));
        statement.execute(member + "'STAFF', 'REMOVED', now())");
    }

    @Test
    @DisplayName("statuses, roles and one current membership are enforced")
    void rulesAreEnforced() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("org_rules"));
             Statement statement = connection.createStatement()) {
            assertRulesHold(statement);
        }
    }

    @Test
    @DisplayName("tables Hibernate created first still get the rules")
    void rulesApplyWhenHibernateCreatedTheTablesFirst() throws Exception {
        String url = MigratedDatabases.create("org_hibernate_first", "23");
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE organisation (
                        id BIGSERIAL PRIMARY KEY,
                        legal_name VARCHAR(200) NOT NULL,
                        display_name VARCHAR(120),
                        registration_number VARCHAR(100),
                        registered_country VARCHAR(2),
                        status VARCHAR(20) NOT NULL,
                        status_reason VARCHAR(500),
                        created_by BIGINT NOT NULL REFERENCES users(id),
                        created_at TIMESTAMP NOT NULL
                    )""");
            statement.execute("""
                    CREATE TABLE organisation_membership (
                        id BIGSERIAL PRIMARY KEY,
                        organisation_id BIGINT NOT NULL REFERENCES organisation(id),
                        user_id BIGINT NOT NULL REFERENCES users(id),
                        role VARCHAR(20) NOT NULL,
                        status VARCHAR(20) NOT NULL,
                        created_at TIMESTAMP NOT NULL
                    )""");
        }
        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
        try (Connection connection = connect(url);
             Statement statement = connection.createStatement()) {
            assertRulesHold(statement);
        }
    }

    @Test
    @DisplayName("invitations need a number, members need a user, and the audit log cannot be changed")
    void invitationAndAuditRulesAreEnforced() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("org_invitations"));
             Statement statement = connection.createStatement()) {
            long user = insertedId(statement,
                    "INSERT INTO users (name, email, role) VALUES ('a', 'a@example.com', 'TENANT')");
            long org = insertedId(statement,
                    "INSERT INTO organisation (legal_name, created_by) VALUES ('Acme', " + user + ")");
            String invite = "INSERT INTO organisation_membership "
                    + "(organisation_id, role, status, invited_phone, expires_at) VALUES (" + org + ", 'STAFF', ";

            assertThrows(SQLException.class, () -> statement.execute(invite + "'INVITED', NULL, now())"));
            assertThrows(SQLException.class, () -> statement.execute(invite + "'ACTIVE', '+254712345678', now())"));
            statement.execute(invite + "'INVITED', '+254712345678', now())");

            statement.execute("INSERT INTO organisation_audit_event "
                    + "(organisation_id, actor_id, action, target_type) VALUES ("
                    + org + ", " + user + ", 'MEMBER_INVITED', 'MEMBERSHIP')");
            assertThrows(SQLException.class, () -> statement.execute(
                    "UPDATE organisation_audit_event SET action = 'CHANGED'"));
            assertThrows(SQLException.class, () -> statement.execute("DELETE FROM organisation_audit_event"));
            assertThrows(SQLException.class, () -> statement.execute("TRUNCATE organisation_audit_event"));
        }
    }

    @Test
    @DisplayName("listing owners are indexed")
    void ownerColumnIsIndexed() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("org_owner_index"));
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT to_regclass('public.idx_properties_owner_id') IS NOT NULL")) {
            rs.next();
            assertTrue(rs.getBoolean(1));
        }
    }
}
