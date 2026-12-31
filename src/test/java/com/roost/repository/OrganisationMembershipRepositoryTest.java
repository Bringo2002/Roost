package com.roost.repository;

import com.roost.model.MembershipRole;
import com.roost.model.MembershipStatus;
import com.roost.model.Organisation;
import com.roost.model.OrganisationMembership;
import com.roost.model.OrganisationStatus;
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
import org.springframework.data.domain.Slice;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Membership rules and queries against a real PostgreSQL. */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class OrganisationMembershipRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private OrganisationMembershipRepository memberships;

    @Autowired
    private OrganisationRepository organisations;

    @Autowired
    private TestEntityManager em;

    private User alice;
    private User bob;
    private Organisation acme;

    @BeforeEach
    void setUp() {
        alice = persistUser("alice");
        bob = persistUser("bob");
        acme = em.persist(new Organisation("Acme Ltd", "Acme", null, "KE", alice));
    }

    private User persistUser(String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        u.setPassword("hashed-password");
        u.setRole(Role.TENANT);
        return em.persist(u);
    }

    private OrganisationMembership member(User user, MembershipStatus status) {
        return new OrganisationMembership(acme, user, MembershipRole.STAFF, status);
    }

    @Test
    @DisplayName("a new organisation is a draft")
    void startsAsDraft() {
        assertEquals(OrganisationStatus.DRAFT, acme.getStatus());
        assertEquals(1, organisations.countByCreatedBy(alice));
        assertEquals(0, organisations.countByCreatedBy(bob));
    }

    @Test
    @DisplayName("one person cannot have two current memberships of an organisation")
    void oneCurrentMembershipPerPerson() {
        em.persistAndFlush(member(alice, MembershipStatus.ACTIVE));

        assertThrows(PersistenceException.class,
                () -> em.persistAndFlush(member(alice, MembershipStatus.SUSPENDED)));
    }

    @Test
    @DisplayName("a removed member can join again")
    void removedMemberCanRejoin() {
        em.persistAndFlush(member(alice, MembershipStatus.REMOVED));
        em.persistAndFlush(member(alice, MembershipStatus.ACTIVE));

        assertEquals(2, memberships.count());
    }

    @Test
    @DisplayName("lookups return only that person's memberships with that status")
    void lookupsAreScopedToPersonAndStatus() {
        em.persist(member(alice, MembershipStatus.ACTIVE));
        em.persist(member(bob, MembershipStatus.REMOVED));
        em.flush();
        em.clear();

        Slice<OrganisationMembership> mine = memberships.findByUserAndStatus(
                alice, MembershipStatus.ACTIVE, PageRequest.of(0, 20));

        assertEquals(1, mine.getNumberOfElements());
        assertEquals("Acme Ltd", mine.getContent().get(0).getOrganisation().getLegalName());
        assertTrue(memberships.findByOrganisation_IdAndUserAndStatus(
                acme.getId(), alice, MembershipStatus.ACTIVE).isPresent());
        assertTrue(memberships.findByOrganisation_IdAndUserAndStatus(
                acme.getId(), bob, MembershipStatus.ACTIVE).isEmpty());
    }

    private OrganisationMembership invite(String phone, LocalDateTime expiresAt) {
        return OrganisationMembership.invitation(
                acme, phone, MembershipRole.STAFF, alice, LocalDateTime.now(), expiresAt);
    }

    @Test
    @DisplayName("a number has one open invitation per organisation")
    void oneOpenInvitationPerNumber() {
        em.persistAndFlush(invite("+254712345678", LocalDateTime.now().plusDays(14)));

        assertThrows(PersistenceException.class, () -> em.persistAndFlush(
                invite("+254712345678", LocalDateTime.now().plusDays(14))));
    }

    @Test
    @DisplayName("expired invitations are not offered")
    void expiredInvitationsAreLeftOut() {
        em.persist(invite("+254712345678", LocalDateTime.now().minusDays(1)));
        em.flush();

        assertTrue(memberships.findByInvitedPhoneAndStatusAndExpiresAtAfter("+254712345678",
                MembershipStatus.INVITED, LocalDateTime.now(), PageRequest.of(0, 20)).isEmpty());
    }

    @Test
    @DisplayName("accepting an invitation gives it a user, once")
    void acceptingActivates() {
        OrganisationMembership invitation = em.persistAndFlush(
                invite("+254712345678", LocalDateTime.now().plusDays(14)));

        invitation.accept(bob, LocalDateTime.now());
        em.flush();

        assertEquals(MembershipStatus.ACTIVE, invitation.getStatus());
        assertEquals(bob, invitation.getUser());
        assertThrows(IllegalStateException.class, () -> invitation.accept(bob, LocalDateTime.now()));
    }
}
