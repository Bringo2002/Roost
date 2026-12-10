package com.roost.repository;

import com.roost.testsupport.SharedPostgres;
import jakarta.persistence.EntityManager;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Starts Hibernate in validate mode on a database that only Flyway has
 * touched. If any table or column an entity maps is missing from the
 * migrations, or has an incompatible type, the application context fails to
 * start and the message names the first problem. This is the check that has
 * to pass before the aws profile can switch from ddl-auto=update to validate.
 *
 * <p>It gets its own database inside the shared container, because the
 * default one already holds tables that other tests let Hibernate create.
 * Flyway is run by hand before the context starts: inside a @DataJpaTest
 * Hibernate comes up first, so validation would otherwise see an empty
 * database.
 */
@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.sql.init.mode=never"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class SchemaValidationTest {

    private static final String DATABASE = "schema_validation";

    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @DynamicPropertySource
    static void emptyDatabase(DynamicPropertyRegistry registry) throws SQLException {
        try (Connection admin = DriverManager.getConnection(
                postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute("CREATE DATABASE " + DATABASE);
        }
        String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(?=\\?|$)", "/" + DATABASE);
        // Flyway has to finish before Hibernate validates, and in a
        // @DataJpaTest it would run after. So build the schema here, with
        // the migrations only, before the context starts.
        Flyway.configure()
                .dataSource(url, postgres.getUsername(), postgres.getPassword())
                .load()
                .migrate();
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Autowired
    private EntityManager entityManager;

    @Test
    @DisplayName("the Flyway migrations alone create everything the entities map")
    void migrationsCoverEveryEntity() {
        Number applied = (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM flyway_schema_history")
                .getSingleResult();

        assertTrue(applied.longValue() > 0, "Flyway should have built the schema");
    }
}
