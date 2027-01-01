package com.roost.repository;

import com.roost.model.AssignmentStatus;
import com.roost.model.AssignmentType;
import com.roost.model.Organisation;
import com.roost.model.Property;
import com.roost.model.PropertyAssignment;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.testsupport.SharedPostgres;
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
import org.springframework.data.domain.PageRequest;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Assignment rules against a real PostgreSQL. */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PropertyAssignmentRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private PropertyAssignmentRepository assignments;

    @Autowired
    private TestEntityManager em;

    private User admin;
    private User staff;
    private Organisation acme;
    private Property flat;

    @BeforeEach
    void setUp() {
        admin = persistUser("admin");
        staff = persistUser("staff");
        acme = em.persist(new Organisation("Acme Ltd", "Acme", null, "KE", admin));
        flat = new Property();
        flat.setTitle("a flat");
        flat.setDescription("desc");
        flat.setLocation("Nairobi");
        flat.setPrice(10000);
        flat.setBedrooms(1);
        flat.setType("RENTAL");
        flat.setPublisher(acme, staff);
        em.persistAndFlush(flat);
    }

    private User persistUser(String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        u.setPassword("hashed-password");
        u.setRole(Role.TENANT);
        return em.persist(u);
    }

    private PropertyAssignment grant() {
        return PropertyAssignment.grant(flat, acme, staff, AssignmentType.MANAGER, admin, LocalDateTime.now());
    }

    @Test
    @DisplayName("one current assignment per person and purpose, and again after revoking")
    void oneCurrentAssignment() {
        PropertyAssignment first = em.persistAndFlush(grant());
        first.revoke(admin, "moved", LocalDateTime.now());
        em.flush();
        em.persistAndFlush(grant());

        assertEquals(1, assignments.findByProperty_IdAndStatus(
                flat.getId(), AssignmentStatus.ACTIVE, PageRequest.of(0, 20)).getNumberOfElements());
        assertThrows(PersistenceException.class, () -> em.persistAndFlush(grant()));
    }

    @Test
    @DisplayName("deleting a listing removes its assignments")
    void deletingTheListingRemovesAssignments() {
        em.persistAndFlush(grant());
        em.clear();

        em.remove(em.find(Property.class, flat.getId()));
        em.flush();

        assertEquals(0, assignments.count());
    }

    @Test
    @DisplayName("a publisher and a contact go together")
    void publisherNeedsContact() {
        assertThrows(IllegalArgumentException.class, () -> flat.setPublisher(acme, null));
        assertThrows(IllegalArgumentException.class, () -> new Property().setPublisher(null, staff));
        flat.setPublisher(null, null);
        assertNull(flat.getContactUser());
    }
}
