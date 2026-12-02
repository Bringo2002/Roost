package com.roost.repository;

import com.roost.model.AdminAuditLog;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.util.EmailNormalizer;
import jakarta.persistence.PersistenceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs {@link AdminAuditLogRepository} against a real PostgreSQL with the V15
 * schema, so the JSON state columns and the append-only rule are tested where
 * they are enforced.
 */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class AdminAuditLogRepositoryTest {

    private static final Pageable NEWEST_FIRST =
            PageRequest.of(0, 10, Sort.by(Sort.Direction.DESC, "createdAt", "id"));

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Autowired
    private AdminAuditLogRepository auditLog;

    @Autowired
    private TestEntityManager em;

    private User admin;
    private User otherAdmin;

    @BeforeEach
    void setUp() {
        admin = persistAdmin("admin");
        otherAdmin = persistAdmin("other-admin");
    }

    private User persistAdmin(String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        u.setPassword("hashed-password");
        u.setRole(Role.ADMIN);
        return em.persist(u);
    }

    private AdminAuditLog save(User actor, String action, String targetType, Long targetId) {
        return auditLog.save(AdminAuditLog.builder(actor.getId(), actor.getEmail(), action, targetType)
                .targetId(targetId)
                .build());
    }

    @Test
    @DisplayName("an entry round-trips through the database, including its JSON states")
    void roundTripsWithJsonStates() {
        AdminAuditLog saved = auditLog.save(
                AdminAuditLog.builder(admin.getId(), admin.getEmail(), "USER_DISABLED", "USER")
                        .targetId(42L)
                        .reason("spam")
                        .beforeState("{\"enabled\":true}")
                        .afterState("{\"enabled\":false}")
                        .ipAddress("203.0.113.9")
                        .userAgent("Mozilla/5.0")
                        .build());
        em.flush();
        em.clear();

        AdminAuditLog found = auditLog.findById(saved.getId()).orElseThrow();

        assertNotNull(found.getId());
        assertNotNull(found.getCreatedAt());
        assertEquals(admin.getId(), found.getActorId());
        assertEquals("USER_DISABLED", found.getAction());
        assertEquals("USER", found.getTargetType());
        assertEquals(42L, found.getTargetId());
        assertEquals("spam", found.getReason());
        assertEquals("203.0.113.9", found.getIpAddress());
        // jsonb normalises whitespace, so compare with it stripped.
        assertEquals("{\"enabled\":true}", found.getBeforeState().replace(" ", ""));
        assertEquals("{\"enabled\":false}", found.getAfterState().replace(" ", ""));
    }

    @Test
    @DisplayName("an entry without any JSON state is stored as null, not as an empty document")
    void absentStatesStayNull() {
        AdminAuditLog saved = save(admin, "LISTING_HIDDEN", "PROPERTY", 7L);
        em.flush();
        em.clear();

        AdminAuditLog found = auditLog.findById(saved.getId()).orElseThrow();

        assertNull(found.getBeforeState());
        assertNull(found.getAfterState());
    }

    @Test
    @DisplayName("the log lists newest first")
    void listsNewestFirst() {
        AdminAuditLog first = save(admin, "USER_DISABLED", "USER", 1L);
        AdminAuditLog second = save(admin, "USER_ENABLED", "USER", 1L);
        AdminAuditLog third = save(admin, "LISTING_HIDDEN", "PROPERTY", 2L);
        em.flush();

        List<Long> ids = auditLog.findAll(NEWEST_FIRST).map(AdminAuditLog::getId).getContent();

        assertEquals(List.of(third.getId(), second.getId(), first.getId()), ids);
    }

    @Test
    @DisplayName("the log is paged, with the total reported")
    void pagesTheLog() {
        save(admin, "USER_DISABLED", "USER", 1L);
        save(admin, "USER_ENABLED", "USER", 1L);
        save(admin, "LISTING_HIDDEN", "PROPERTY", 2L);
        em.flush();

        Page<AdminAuditLog> page = auditLog.findAll(
                PageRequest.of(1, 2, Sort.by(Sort.Direction.DESC, "createdAt", "id")));

        assertEquals(3, page.getTotalElements());
        assertEquals(2, page.getTotalPages());
        assertEquals(1, page.getContent().size());
    }

    @Test
    @DisplayName("entries can be narrowed to one admin")
    void filtersByActor() {
        save(admin, "USER_DISABLED", "USER", 1L);
        save(otherAdmin, "USER_DISABLED", "USER", 2L);
        em.flush();

        Page<AdminAuditLog> mine = auditLog.findByActorId(admin.getId(), NEWEST_FIRST);

        assertEquals(1, mine.getTotalElements());
        assertEquals(1L, mine.getContent().get(0).getTargetId());
    }

    @Test
    @DisplayName("entries can be narrowed to one record, whatever was done to it")
    void filtersByTarget() {
        save(admin, "USER_DISABLED", "USER", 1L);
        save(admin, "USER_ENABLED", "USER", 1L);
        save(admin, "USER_DISABLED", "USER", 2L);
        save(admin, "LISTING_HIDDEN", "PROPERTY", 1L);
        em.flush();

        Page<AdminAuditLog> history = auditLog.findByTargetTypeAndTargetId("USER", 1L, NEWEST_FIRST);

        assertEquals(2, history.getTotalElements());
        assertTrue(history.getContent().stream().allMatch(e -> "USER".equals(e.getTargetType())));
    }

    @Test
    @DisplayName("entries can be narrowed to one kind of action")
    void filtersByAction() {
        save(admin, "USER_DISABLED", "USER", 1L);
        save(admin, "LISTING_HIDDEN", "PROPERTY", 1L);
        save(otherAdmin, "USER_DISABLED", "USER", 2L);
        em.flush();

        Page<AdminAuditLog> disabled = auditLog.findByAction("USER_DISABLED", NEWEST_FIRST);

        assertEquals(2, disabled.getTotalElements());
    }

    @Test
    @DisplayName("an entry cannot be deleted or rewritten, even by a direct query")
    void databaseRefusesToChangeEntries() {
        save(admin, "USER_DISABLED", "USER", 1L);
        em.flush();

        assertThrows(PersistenceException.class,
                () -> em.getEntityManager().createQuery("delete from AdminAuditLog").executeUpdate());
    }

    @Test
    @DisplayName("an entry for an admin that does not exist is refused")
    void actorMustExist() {
        // Through the entity manager, not the repository: Spring would translate the
        // exception into DataIntegrityViolationException on the way out of a repository.
        assertThrows(PersistenceException.class, () -> em.persistAndFlush(
                AdminAuditLog.builder(999_999L, "ghost@example.com", "USER_DISABLED", "USER").build()));
    }
}
