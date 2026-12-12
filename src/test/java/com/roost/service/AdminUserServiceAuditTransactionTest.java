package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.AdminAuditLogRepository;
import com.roost.repository.UserRepository;
import com.roost.util.EmailNormalizer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves, against a real PostgreSQL and real transactions, that an admin
 * change and its audit entry stand or fall together. The tests do not run in a
 * surrounding test transaction (that would hide the commit and the rollback),
 * so each uses its own users; the audit log is append-only and cannot be
 * cleaned up between tests.
 */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
@Import({AdminUserService.class, AdminAuditService.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class AdminUserServiceAuditTransactionTest {

    private static final PageRequest FIRST_PAGE = PageRequest.of(0, 10);

    // Deliberately not SharedPostgres: this test commits real rows (NOT_SUPPORTED above). On the
    // shared database they would show up in the repository tests that count rows and roll back.
    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Autowired
    private AdminUserService service;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AdminAuditLogRepository auditLog;

    private User admin;
    private User target;

    @BeforeEach
    void setUp() {
        // Earlier tests leave committed admins behind, and they cannot be deleted (audit entries
        // point at them). Switch them off so each test starts with no other active admin.
        userRepository.findAll().stream()
                .filter(u -> u.getRole() == Role.ADMIN)
                .forEach(u -> {
                    u.setEnabled(false);
                    userRepository.save(u);
                });
        admin = saveUser("admin", Role.ADMIN);
        target = saveUser("target", Role.TENANT);
    }

    private User saveUser(String prefix, Role role) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        u.setPassword("hashed-password");
        u.setRole(role);
        return userRepository.save(u);
    }

    private Page<AdminAuditLog> entriesAbout(User user) {
        return auditLog.findByTargetTypeAndTargetId("USER", user.getId(), FIRST_PAGE);
    }

    @Test
    @DisplayName("disabling a user commits the change and its audit entry together")
    void changeAndEntryCommitTogether() {
        service.setEnabled(admin, target.getId(), false);

        assertFalse(userRepository.findById(target.getId()).orElseThrow().isEnabled());
        Page<AdminAuditLog> entries = entriesAbout(target);
        assertEquals(1, entries.getTotalElements());
        AdminAuditLog entry = entries.getContent().get(0);
        assertEquals("USER_DISABLED", entry.getAction());
        assertEquals(admin.getId(), entry.getActorId());
        assertEquals(admin.getEmail(), entry.getActorEmail());
        assertEquals("{\"enabled\":true}", entry.getBeforeState().replace(" ", ""));
        assertEquals("{\"enabled\":false}", entry.getAfterState().replace(" ", ""));
    }

    @Test
    @DisplayName("locking a user commits the change and its audit entry together")
    void lockAndEntryCommitTogether() {
        service.setLocked(admin, target.getId(), true);

        assertFalse(userRepository.findById(target.getId()).orElseThrow().isAccountNonLocked());
        AdminAuditLog entry = entriesAbout(target).getContent().get(0);
        assertEquals("USER_LOCKED", entry.getAction());
        assertEquals("{\"locked\":false}", entry.getBeforeState().replace(" ", ""));
        assertEquals("{\"locked\":true}", entry.getAfterState().replace(" ", ""));
    }

    @Test
    @DisplayName("when the audit entry cannot be written, the user change is rolled back")
    void changeRollsBackWhenTheEntryFails() {
        // An admin that is not in the users table: the log's foreign key refuses the entry.
        User ghost = new User();
        ghost.setId(999_999L);
        ghost.setEmail("ghost@example.com");
        ghost.setRole(Role.ADMIN);

        assertThrows(RuntimeException.class, () -> service.setEnabled(ghost, target.getId(), false));

        assertTrue(userRepository.findById(target.getId()).orElseThrow().isEnabled(),
                "the user must still be enabled: the change rolled back with the failed entry");
        assertEquals(0, entriesAbout(target).getTotalElements());
    }

    // ── safety rules, against a real database ────────────────────────────

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    @Test
    @DisplayName("an admin cannot disable or lock themselves, and the database is unchanged")
    void selfProtectionHoldsInTheDatabase() {
        ApiException disable = assertThrows(ApiException.class,
                () -> service.setEnabled(admin, admin.getId(), false));
        ApiException lock = assertThrows(ApiException.class,
                () -> service.setLocked(admin, admin.getId(), true));

        assertEquals(HttpStatus.FORBIDDEN, disable.getStatus());
        assertEquals(HttpStatus.FORBIDDEN, lock.getStatus());
        assertTrue(reload(admin).isEnabled());
        assertTrue(reload(admin).isAccountNonLocked());
        assertEquals(0, entriesAbout(admin).getTotalElements());
    }

    @Test
    @DisplayName("the only active admin cannot be disabled or locked, even by an admin who is leaving")
    void lastActiveAdminIsProtectedInTheDatabase() {
        // Still able to sign in, but waiting out a deletion grace period, so not counted as "remaining".
        User leaving = saveUser("leaving-admin", Role.ADMIN);
        leaving.setDeletionScheduledAt(LocalDateTime.now().plusDays(10));
        userRepository.save(leaving);

        ApiException disable = assertThrows(ApiException.class,
                () -> service.setEnabled(leaving, admin.getId(), false));
        ApiException lock = assertThrows(ApiException.class,
                () -> service.setLocked(leaving, admin.getId(), true));

        assertEquals(HttpStatus.CONFLICT, disable.getStatus());
        assertEquals(HttpStatus.CONFLICT, lock.getStatus());
        assertTrue(reload(admin).isEnabled());
        assertTrue(reload(admin).isAccountNonLocked());
        assertEquals(0, entriesAbout(admin).getTotalElements());
    }

    @Test
    @DisplayName("with a second active admin, one admin can disable the other")
    void anAdminCanBeDisabledWhenAnotherRemains() {
        User second = saveUser("second-admin", Role.ADMIN);

        service.setEnabled(admin, second.getId(), false);

        assertFalse(reload(second).isEnabled());
        assertEquals(1, entriesAbout(second).getTotalElements());
    }

    // ── changing a role, against a real database ─────────────────────────

    @Test
    @DisplayName("promoting a user commits the new role and its audit entry together")
    void promotionAndEntryCommitTogether() {
        service.setRole(admin, target.getId(), "ADMIN", "new support lead");

        assertEquals(Role.ADMIN, reload(target).getRole());
        AdminAuditLog entry = entriesAbout(target).getContent().get(0);
        assertEquals("USER_ROLE_CHANGED", entry.getAction());
        assertEquals("new support lead", entry.getReason());
        assertEquals("{\"role\":\"TENANT\"}", entry.getBeforeState().replace(" ", ""));
        assertEquals("{\"role\":\"ADMIN\"}", entry.getAfterState().replace(" ", ""));
    }

    @Test
    @DisplayName("when the audit entry cannot be written, the role change is rolled back")
    void roleChangeRollsBackWhenTheEntryFails() {
        User ghost = new User();
        ghost.setId(999_999L);
        ghost.setEmail("ghost@example.com");
        ghost.setRole(Role.ADMIN);

        assertThrows(RuntimeException.class,
                () -> service.setRole(ghost, target.getId(), "LANDLORD", null));

        assertEquals(Role.TENANT, reload(target).getRole());
        assertEquals(0, entriesAbout(target).getTotalElements());
    }

    @Test
    @DisplayName("the only active admin cannot be demoted, and nothing changes")
    void lastAdminCannotBeDemotedInTheDatabase() {
        User leaving = saveUser("leaving-admin", Role.ADMIN);
        leaving.setDeletionScheduledAt(LocalDateTime.now().plusDays(10));
        userRepository.save(leaving);

        ApiException error = assertThrows(ApiException.class,
                () -> service.setRole(leaving, admin.getId(), "TENANT", "left the team"));

        assertEquals(HttpStatus.CONFLICT, error.getStatus());
        assertEquals(Role.ADMIN, reload(admin).getRole());
        assertEquals(0, entriesAbout(admin).getTotalElements());
    }
}
