package com.roost.testsupport;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.testcontainers.containers.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

/**
 * Hands out new, empty-of-test-data databases that already have the Flyway
 * migrations applied, on the {@link SharedPostgres} container.
 *
 * <p>Running every migration from V1 for each test takes noticeable time, and
 * the migration tests need a fresh database each. So the migrated schema is
 * built once per target version, in a template database, and each test gets a
 * copy ({@code CREATE DATABASE ... TEMPLATE ...}), which is much cheaper than
 * migrating again. The copy includes {@code flyway_schema_history}, so a test
 * can migrate it further and Flyway sees exactly what it would on a database
 * migrated step by step.
 *
 * <p>Callers still choose a database name that no other test uses. Do not
 * connect to, or change, the template databases: Postgres refuses to copy a
 * template that has open connections.
 *
 * <p>Use it only where the migration is set-up. A test that is about the
 * migration run itself (its result, or how it handles data that already exists)
 * must keep calling Flyway directly.
 */
public final class MigratedDatabases {

    private static final Set<String> BUILT_TEMPLATES = new HashSet<>();

    private MigratedDatabases() {
    }

    /** A copy of a database with every migration applied. Returns its JDBC URL. */
    public static String create(String name) throws SQLException {
        return create(name, null);
    }

    /**
     * A copy of a database migrated up to and including {@code version} (for
     * example {@code "12"}); a {@code null} version means every migration.
     * Returns the JDBC URL of the new database.
     */
    public static synchronized String create(String name, String version) throws SQLException {
        String template = "migrated_template_"
                + (version == null ? "latest" : version.replaceAll("[^A-Za-z0-9]", "_").toLowerCase());
        if (!BUILT_TEMPLATES.contains(template)) {
            execute("DROP DATABASE IF EXISTS " + template);
            execute("CREATE DATABASE " + template);
            FluentConfiguration flyway = Flyway.configure().dataSource(
                    urlFor(template), postgres().getUsername(), postgres().getPassword());
            if (version != null) {
                flyway.target(version);
            }
            flyway.load().migrate();
            BUILT_TEMPLATES.add(template);
        }
        execute("CREATE DATABASE " + name + " TEMPLATE " + template);
        return urlFor(name);
    }

    private static PostgreSQLContainer<?> postgres() {
        return SharedPostgres.container();
    }

    private static String urlFor(String database) {
        return postgres().getJdbcUrl().replaceFirst("/[^/?]+(?=\\?|$)", "/" + database);
    }

    private static void execute(String sql) throws SQLException {
        try (Connection admin = DriverManager.getConnection(
                postgres().getJdbcUrl(), postgres().getUsername(), postgres().getPassword());
             Statement statement = admin.createStatement()) {
            statement.execute(sql);
        }
    }
}
