package com.roost.repository;

import com.roost.model.Role;
import com.roost.model.User;
import com.roost.testsupport.SharedPostgres;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Guards the V4 migration: user emails must be stored trimmed and lowercase,
 * so exact-match lookups can't miss an account (or create a duplicate) over
 * capitalization. Runs against a real PostgreSQL (Testcontainers) with the
 * Flyway migrations applied, same pattern as the other repository tests.
 */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UserRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private UserRepository userRepository;

    private static User user(String email) {
        User u = new User();
        u.setName("Test User");
        u.setEmail(email);
        u.setPassword("hashed-password");
        u.setRole(Role.TENANT);
        return u;
    }

    @Test
    @DisplayName("stores and finds a canonical (lowercase) email")
    void acceptsCanonicalEmail() {
        userRepository.saveAndFlush(user("ada@example.com"));

        assertTrue(userRepository.findByEmail("ada@example.com").isPresent());
    }

    @Test
    @DisplayName("rejects an email containing uppercase letters")
    void rejectsMixedCaseEmail() {
        assertThrows(DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(user("Ada@Example.com")));
    }

    @Test
    @DisplayName("rejects an email with leading or trailing whitespace")
    void rejectsPaddedEmail() {
        assertThrows(DataIntegrityViolationException.class,
                () -> userRepository.saveAndFlush(user(" ada@example.com ")));
    }

    // ── active admins ────────────────────────────────────────────────────

    /** No such user, so "everyone except this id" means everyone. */
    private static final Long NOBODY = 0L;

    private static User account(Role role) {
        User u = user("acct+" + System.nanoTime() + "@example.com");
        u.setRole(role);
        return u;
    }

    @Test
    @DisplayName("counts the other admins who can sign in, and leaves out the one named")
    void countsOtherActiveAdmins() {
        long others = userRepository.countActiveAdminsExcept(NOBODY);
        User first = userRepository.saveAndFlush(account(Role.ADMIN));
        User second = userRepository.saveAndFlush(account(Role.ADMIN));

        assertEquals(others + 2, userRepository.countActiveAdminsExcept(NOBODY));
        assertEquals(others + 1, userRepository.countActiveAdminsExcept(first.getId()));
        assertEquals(others + 1, userRepository.countActiveAdminsExcept(second.getId()));
    }

    @Test
    @DisplayName("an admin who is disabled, locked, or scheduled for deletion does not count")
    void ignoresAdminsWhoCannotSignIn() {
        long before = userRepository.countActiveAdminsExcept(NOBODY);

        User disabled = account(Role.ADMIN);
        disabled.setEnabled(false);
        User locked = account(Role.ADMIN);
        locked.setAccountNonLocked(false);
        User leaving = account(Role.ADMIN);
        leaving.setDeletionScheduledAt(LocalDateTime.now().plusDays(10));
        userRepository.saveAndFlush(disabled);
        userRepository.saveAndFlush(locked);
        userRepository.saveAndFlush(leaving);

        assertEquals(before, userRepository.countActiveAdminsExcept(NOBODY));
    }

    @Test
    @DisplayName("tenants and landlords are never counted, however active")
    void ignoresEveryoneWhoIsNotAnAdmin() {
        long before = userRepository.countActiveAdminsExcept(NOBODY);

        userRepository.saveAndFlush(account(Role.TENANT));
        userRepository.saveAndFlush(account(Role.LANDLORD));

        assertEquals(before, userRepository.countActiveAdminsExcept(NOBODY));
    }
}
