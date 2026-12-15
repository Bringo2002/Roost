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

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.time.LocalDateTime;
import java.util.List;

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

    // ── searching users ──────────────────────────────────────────────────

    private static final Pageable NEWEST_FIRST = PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "id"));

    /** A lower-case token no other test's data contains, so a search sees only this test's users. */
    private static String token() {
        return "qz" + System.nanoTime();
    }

    private User saved(String name, String email, Role role) {
        User u = user(email);
        u.setName(name);
        u.setRole(role);
        return userRepository.saveAndFlush(u);
    }

    @Test
    @DisplayName("finds users by a fragment of their name, ignoring case")
    void searchesByName() {
        String token = token();
        User match = saved("Wanjiku " + token.toUpperCase() + " Mwangi", "w" + token + "@example.com", Role.TENANT);
        saved("Someone Else", "decoy" + System.nanoTime() + "@example.org", Role.TENANT);

        Page<User> found = userRepository.search("%" + token + "%", null, NEWEST_FIRST);

        assertEquals(1, found.getTotalElements());
        assertEquals(match.getId(), found.getContent().get(0).getId());
    }

    @Test
    @DisplayName("finds users by a fragment of their email")
    void searchesByEmail() {
        String token = token();
        User match = saved("Plain Name", "plain." + token + "@example.com", Role.LANDLORD);
        saved("Other Person", "decoy" + System.nanoTime() + "@example.com", Role.LANDLORD);

        Page<User> found = userRepository.search("%" + token + "%", null, NEWEST_FIRST);

        assertEquals(1, found.getTotalElements());
        assertEquals(match.getId(), found.getContent().get(0).getId());
    }

    @Test
    @DisplayName("a role narrows the matches to that role only")
    void searchesWithinARole() {
        String token = token();
        saved("Tenant " + token, "t" + token + "@example.com", Role.TENANT);
        User landlord = saved("Landlord " + token, "l" + token + "@example.com", Role.LANDLORD);
        saved("Admin " + token, "a" + token + "@example.com", Role.ADMIN);

        assertEquals(3, userRepository.search("%" + token + "%", null, NEWEST_FIRST).getTotalElements());

        Page<User> landlords = userRepository.search("%" + token + "%", Role.LANDLORD, NEWEST_FIRST);
        assertEquals(1, landlords.getTotalElements());
        assertEquals(landlord.getId(), landlords.getContent().get(0).getId());
    }

    @Test
    @DisplayName("nothing matching gives an empty page, not an error")
    void noMatchIsAnEmptyPage() {
        Page<User> found = userRepository.search("%" + token() + "%", null, NEWEST_FIRST);

        assertEquals(0, found.getTotalElements());
        assertEquals(List.of(), found.getContent());
    }

    @Test
    @DisplayName("a pattern's wildcards can be escaped with !, so a % or _ in the search text is taken literally")
    void escapedWildcardsAreLiteral() {
        String token = token();
        User literal = saved("100%_off " + token, "lit" + token + "@example.com", Role.TENANT);
        saved("1000 off " + token, "wild" + token + "@example.com", Role.TENANT);

        // "100%_off" with its % and _ escaped: only the user whose name really contains them.
        Page<User> found = userRepository.search("%100!%!_off " + token + "%", null, NEWEST_FIRST);

        assertEquals(1, found.getTotalElements());
        assertEquals(literal.getId(), found.getContent().get(0).getId());
    }

    @Test
    @DisplayName("results are paged and follow the requested order")
    void pagesAndOrdersResults() {
        String token = token();
        User first = saved("A " + token, "a" + token + "@example.com", Role.TENANT);
        User second = saved("B " + token, "b" + token + "@example.com", Role.TENANT);
        User third = saved("C " + token, "c" + token + "@example.com", Role.TENANT);
        String pattern = "%" + token + "%";
        Sort newestFirst = Sort.by(Sort.Direction.DESC, "id");

        Page<User> firstPage = userRepository.search(pattern, null, PageRequest.of(0, 2, newestFirst));
        Page<User> secondPage = userRepository.search(pattern, null, PageRequest.of(1, 2, newestFirst));

        assertEquals(3, firstPage.getTotalElements());
        assertEquals(2, firstPage.getTotalPages());
        assertEquals(List.of(third.getId(), second.getId()),
                firstPage.getContent().stream().map(User::getId).toList());
        assertEquals(List.of(first.getId()), secondPage.getContent().stream().map(User::getId).toList());
    }

    @Test
    @DisplayName("registering a push token clears it from every other account")
    void deviceTokenBelongsToOneAccount() {
        String token = token();
        User first = user("first" + token + "@example.com");
        first.setDeviceToken("device-" + token);
        first = userRepository.saveAndFlush(first);
        User second = saved("Second " + token, "second" + token + "@example.com", Role.TENANT);

        int cleared = userRepository.clearDeviceTokenFromOtherUsers("device-" + token, second.getId());

        assertEquals(1, cleared);
        assertEquals(null, userRepository.findById(first.getId()).orElseThrow().getDeviceToken());
    }
}
