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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Checks the rule the database enforces on which verification documents may
 * belong to an authority claim: an identity document never does, and a
 * property document may or may not (V23). A listing refers to its ownership
 * documents directly, so they are saved with no claim.
 */
class VerificationDocumentScopeMigrationTest {

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    private Connection connect(String url) throws SQLException {
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }

    private long insertReturningId(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private long insertLister(Connection connection) throws SQLException {
        return insertReturningId(connection,
                "INSERT INTO users (name, email, role) VALUES ('lister', 'lister@example.com', 'LANDLORD') RETURNING id");
    }

    private long insertClaim(Connection connection, long listerId) throws SQLException {
        long propertyId = insertReturningId(connection,
                "INSERT INTO properties (title, owner_id) VALUES ('t', " + listerId + ") RETURNING id");
        return insertReturningId(connection,
                "INSERT INTO authority_claim (property_id, claimant_id, claim_type) VALUES ("
                        + propertyId + ", " + listerId + ", 'OWNER') RETURNING id");
    }

    /** Saves one document row; {@code claimId} may be null. Each call needs its own storage key. */
    private void insertDocument(Connection connection, long listerId, Long claimId, String docType, String storageKey)
            throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("INSERT INTO verification_document "
                    + "(owner_user_id, claim_id, doc_type, storage_key, content_type, size_bytes, sha256) VALUES ("
                    + listerId + ", " + (claimId == null ? "NULL" : claimId) + ", '" + docType + "', '"
                    + storageKey + "', 'application/pdf', 1000, '" + "a".repeat(64) + "')");
        }
    }

    @Test
    @DisplayName("an identity document with no claim is accepted")
    void identityDocumentWithoutClaimIsAccepted() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("vds_identity_ok"))) {
            long lister = insertLister(connection);

            insertDocument(connection, lister, null, "NATIONAL_ID_FRONT", "verification/identity-ok.pdf");
        }
    }

    @Test
    @DisplayName("an identity document that belongs to a claim is refused")
    void identityDocumentWithClaimIsRefused() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("vds_identity_claim"))) {
            long lister = insertLister(connection);
            long claim = insertClaim(connection, lister);

            assertThrows(SQLException.class,
                    () -> insertDocument(connection, lister, claim, "PASSPORT", "verification/identity-claim.pdf"));
        }
    }

    @Test
    @DisplayName("a property document that belongs to a claim is accepted")
    void propertyDocumentWithClaimIsAccepted() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("vds_property_claim"))) {
            long lister = insertLister(connection);
            long claim = insertClaim(connection, lister);

            insertDocument(connection, lister, claim, "TITLE_DEED", "verification/property-claim.pdf");
        }
    }

    @Test
    @DisplayName("a property document with no claim is accepted")
    void propertyDocumentWithoutClaimIsAccepted() throws Exception {
        try (Connection connection = connect(MigratedDatabases.create("vds_property_no_claim"))) {
            long lister = insertLister(connection);

            insertDocument(connection, lister, null, "TITLE_DEED", "verification/property-no-claim.pdf");
        }
    }

    @Test
    @DisplayName("running V23 over documents already on file keeps them and lets a property document through")
    void migrationKeepsDocumentsAlreadyOnFile() throws Exception {
        String url = MigratedDatabases.create("vds_from_v22", "22");
        try (Connection connection = connect(url)) {
            long lister = insertLister(connection);
            long claim = insertClaim(connection, lister);
            insertDocument(connection, lister, null, "NATIONAL_ID_FRONT", "verification/old-identity.pdf");
            insertDocument(connection, lister, claim, "TITLE_DEED", "verification/old-property.pdf");

            Flyway.configure()
                    .dataSource(url, postgres.getUsername(), postgres.getPassword())
                    .load()
                    .migrate();

            assertEquals(2L, insertReturningId(connection, "SELECT count(*) FROM verification_document"));
            insertDocument(connection, lister, null, "TITLE_DEED", "verification/new-property.pdf");
            assertThrows(SQLException.class,
                    () -> insertDocument(connection, lister, claim, "PASSPORT", "verification/still-refused.pdf"));
        }
    }
}
