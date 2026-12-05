package com.roost.service;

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
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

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
}
