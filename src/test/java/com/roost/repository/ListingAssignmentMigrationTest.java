package com.roost.repository;

import com.roost.testsupport.MigratedDatabases;
import com.roost.testsupport.SharedPostgres;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertThrows;

/** The rules V27 makes the database enforce. */
class ListingAssignmentMigrationTest {

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    private static long insertedId(Statement statement, String sql) throws SQLException {
        try (ResultSet rs = statement.executeQuery(sql + " RETURNING id")) {
            rs.next();
            return rs.getLong(1);
        }
    }

    @Test
    @DisplayName("publisher needs a contact, and an active assignment needs a person")
    void rulesAreEnforced() throws Exception {
        String url = MigratedDatabases.create("listing_assignments");
        try (Connection connection = DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
             Statement statement = connection.createStatement()) {
            long user = insertedId(statement,
                    "INSERT INTO users (name, email, role) VALUES ('a', 'a@example.com', 'TENANT')");
            long org = insertedId(statement,
                    "INSERT INTO organisation (legal_name, created_by) VALUES ('Acme', " + user + ")");
            long listing = insertedId(statement, "INSERT INTO properties (title) VALUES ('t')");
            String assign = "INSERT INTO property_assignment "
                    + "(property_id, assignment_type, status, granted_by, user_id) VALUES (" + listing + ", ";

            assertThrows(SQLException.class, () -> statement.execute(
                    "UPDATE properties SET publisher_organisation_id = " + org));
            statement.execute("UPDATE properties SET publisher_organisation_id = " + org
                    + ", contact_user_id = " + user);
            assertThrows(SQLException.class, () -> statement.execute(
                    assign + "'OWNER', 'ACTIVE', " + user + ", " + user + ")"));
            assertThrows(SQLException.class, () -> statement.execute(
                    assign + "'MANAGER', 'ACTIVE', " + user + ", NULL)"));
            statement.execute(assign + "'MANAGER', 'ACTIVE', " + user + ", " + user + ")");
        }
    }
}
