package com.roost.testsupport;

import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * One PostgreSQL container for the whole test run, instead of one per test
 * class. Starting a container takes several seconds, and the suite used to do
 * it for every database test.
 *
 * <p>This is the "singleton container" pattern from the Testcontainers docs: it
 * is started once, when this class is first used, and never stopped by the
 * tests. Testcontainers' Ryuk helper removes it when the test JVM exits. Do not
 * annotate a field holding it with {@code @Container}: that would stop it at the
 * end of the first class that used it.
 *
 * <p>Tests that need an empty database of their own (migration tests) create
 * one with {@code CREATE DATABASE} under a name no other test uses.
 *
 * <p>A test that commits its data (transaction propagation NOT_SUPPORTED, or
 * {@code @Commit}) must not use the container's default database: its rows would
 * leak into the rollback-based repository tests that share it. Give it its own
 * container, or its own database.
 */
public final class SharedPostgres {

    private static final PostgreSQLContainer<?> CONTAINER =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    static {
        CONTAINER.start();
    }

    private SharedPostgres() {
    }

    /** The running container, shared by every test in this JVM. */
    public static PostgreSQLContainer<?> container() {
        return CONTAINER;
    }
}
