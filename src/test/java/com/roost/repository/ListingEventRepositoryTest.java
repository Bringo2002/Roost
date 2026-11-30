package com.roost.repository;

import com.roost.model.ListingEvent;
import com.roost.model.ListingEventSource;
import com.roost.model.ListingEventType;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for {@link ListingEvent} persistence and the grouped
 * aggregate the ranking job reads, against a real PostgreSQL
 * (Testcontainers) -- same pattern as PropertyReportRepositoryTest.
 *
 * spring.sql.init.mode=never: same reasoning as PropertyRepositoryTest.
 */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Testcontainers
class ListingEventRepositoryTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer<?> postgres =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @Autowired
    private ListingEventRepository listingEventRepository;

    @Autowired
    private TestEntityManager em;

    private User owner;

    @BeforeEach
    void setUp() {
        User u = new User();
        u.setName("owner");
        u.setEmail("owner+" + System.nanoTime() + "@example.com");
        u.setPassword("hashed-password");
        u.setRole(Role.LANDLORD);
        owner = em.persist(u);
    }

    private Property listing(String title) {
        Property p = new Property();
        p.setTitle(title);
        p.setDescription("desc");
        p.setLocation("Nairobi");
        p.setPrice(10000);
        p.setBedrooms(1);
        p.setType("RENTAL");
        p.setLandlordPhone("+254700000000");
        p.setStatus("PUBLISHED");
        p.setAvailable(true);
        p.setOwner(owner);
        return em.persist(p);
    }

    private Property listingAt(String title, Double latitude, Double longitude) {
        Property p = listing(title);
        p.setLatitude(latitude);
        p.setLongitude(longitude);
        return em.persist(p);
    }

    private void userEvent(Long userId, Property property, ListingEventType type, Instant at) {
        em.persist(new ListingEvent(property, userId, null, type, at));
    }

    private void event(Property property, ListingEventType type, Instant at) {
        em.persist(new ListingEvent(property, null, "device-1", type, at));
    }

    @Test
    @DisplayName("countByPropertyAndTypeSince: groups per listing and type, ignoring events before the window")
    void countByPropertyAndTypeSince_groupsWithinWindow() {
        Instant now = Instant.now();
        Instant since = now.minus(7, ChronoUnit.DAYS);
        Property a = listing("a");
        Property b = listing("b");

        event(a, ListingEventType.IMPRESSION, now.minus(1, ChronoUnit.DAYS));
        event(a, ListingEventType.IMPRESSION, now.minus(2, ChronoUnit.DAYS));
        event(a, ListingEventType.CLICK, now.minus(2, ChronoUnit.DAYS));
        event(b, ListingEventType.IMPRESSION, now.minus(3, ChronoUnit.DAYS));
        event(a, ListingEventType.IMPRESSION, now.minus(30, ChronoUnit.DAYS)); // outside window
        em.flush();
        em.clear();

        Map<String, Long> counts = listingEventRepository.countByPropertyAndTypeSince(since).stream()
                .collect(Collectors.toMap(
                        c -> c.getPropertyId() + ":" + c.getEventType(),
                        ListingEventRepository.EventCount::getEventCount));

        assertEquals(3, counts.size());
        assertEquals(2L, counts.get(a.getId() + ":IMPRESSION"));
        assertEquals(1L, counts.get(a.getId() + ":CLICK"));
        assertEquals(1L, counts.get(b.getId() + ":IMPRESSION"));
    }

    @Test
    @DisplayName("countByPropertyAndTypeSince: empty window yields an empty list")
    void countByPropertyAndTypeSince_emptyWindow() {
        listing("quiet");
        em.flush();
        em.clear();

        List<ListingEventRepository.EventCount> counts =
                listingEventRepository.countByPropertyAndTypeSince(Instant.now());

        assertTrue(counts.isEmpty());
    }

    private static final List<String> ENGAGEMENT_TYPES = List.of("CLICK", "SAVE", "CHAT_STARTED", "APPLICATION");

    @Test
    @DisplayName("findEngagementPoints: a user's actions on located listings, newest first, with their coordinates")
    void findEngagementPoints_returnsTheUsersPointsNewestFirst() {
        Instant now = Instant.now();
        Property muthaiga = listingAt("muthaiga", -1.2540, 36.8330);
        Property kilimani = listingAt("kilimani", -1.2900, 36.7850);
        userEvent(owner.getId(), muthaiga, ListingEventType.SAVE, now.minus(2, ChronoUnit.DAYS));
        userEvent(owner.getId(), kilimani, ListingEventType.CLICK, now.minus(1, ChronoUnit.DAYS));
        em.flush();
        em.clear();

        List<ListingEventRepository.EngagementPoint> points = listingEventRepository.findEngagementPoints(
                owner.getId(), now.minus(30, ChronoUnit.DAYS), ENGAGEMENT_TYPES, PageRequest.of(0, 50));

        assertEquals(2, points.size());
        assertEquals("CLICK", points.get(0).getEventType());
        assertEquals(-1.2900, points.get(0).getLatitude());
        assertEquals(36.7850, points.get(0).getLongitude());
        assertEquals("SAVE", points.get(1).getEventType());
        assertEquals(-1.2540, points.get(1).getLatitude());
    }

    @Test
    @DisplayName("findEngagementPoints: leaves out other users, impressions, old events and listings without coordinates")
    void findEngagementPoints_filters() {
        Instant now = Instant.now();
        Long other = owner.getId() + 1_000_000L;
        Property located = listingAt("located", -1.2540, 36.8330);
        Property unlocated = listing("unlocated");
        userEvent(owner.getId(), located, ListingEventType.SAVE, now.minus(1, ChronoUnit.DAYS));       // kept
        userEvent(owner.getId(), located, ListingEventType.IMPRESSION, now.minus(1, ChronoUnit.DAYS)); // not a type asked for
        userEvent(owner.getId(), located, ListingEventType.CLICK, now.minus(60, ChronoUnit.DAYS));     // before the window
        userEvent(owner.getId(), unlocated, ListingEventType.SAVE, now.minus(1, ChronoUnit.DAYS));     // no coordinates
        userEvent(other, located, ListingEventType.SAVE, now.minus(1, ChronoUnit.DAYS));               // someone else
        em.flush();
        em.clear();

        List<ListingEventRepository.EngagementPoint> points = listingEventRepository.findEngagementPoints(
                owner.getId(), now.minus(30, ChronoUnit.DAYS), ENGAGEMENT_TYPES, PageRequest.of(0, 50));

        assertEquals(1, points.size());
        assertEquals("SAVE", points.get(0).getEventType());
    }

    @Test
    @DisplayName("findEngagementPoints: the page size bounds the result, keeping the newest")
    void findEngagementPoints_isBoundedByThePage() {
        Instant now = Instant.now();
        Property p = listingAt("p", -1.2540, 36.8330);
        for (int days = 1; days <= 5; days++) {
            userEvent(owner.getId(), p, ListingEventType.CLICK, now.minus(days, ChronoUnit.DAYS));
        }
        em.flush();
        em.clear();

        List<ListingEventRepository.EngagementPoint> points = listingEventRepository.findEngagementPoints(
                owner.getId(), now.minus(30, ChronoUnit.DAYS), ENGAGEMENT_TYPES, PageRequest.of(0, 2));

        assertEquals(2, points.size());
        assertTrue(points.get(0).getCreatedAt().isAfter(points.get(1).getCreatedAt()));
    }

    @Test
    @DisplayName("findImpressedPropertyIds: a user's impressions since the cutoff, each listing once")
    void findImpressedPropertyIds_distinctRecentImpressionsOfTheUser() {
        Instant now = Instant.now();
        Long other = owner.getId() + 1_000_000L;
        Property seen = listing("seen");
        Property seenTwice = listing("seenTwice");
        Property clickedOnly = listing("clickedOnly");
        Property tooOld = listing("tooOld");
        Property someoneElses = listing("someoneElses");
        userEvent(owner.getId(), seen, ListingEventType.IMPRESSION, now.minus(1, ChronoUnit.DAYS));
        userEvent(owner.getId(), seenTwice, ListingEventType.IMPRESSION, now.minus(1, ChronoUnit.DAYS));
        userEvent(owner.getId(), seenTwice, ListingEventType.IMPRESSION, now.minus(2, ChronoUnit.DAYS));
        userEvent(owner.getId(), clickedOnly, ListingEventType.CLICK, now.minus(1, ChronoUnit.DAYS));
        userEvent(owner.getId(), tooOld, ListingEventType.IMPRESSION, now.minus(20, ChronoUnit.DAYS));
        userEvent(other, someoneElses, ListingEventType.IMPRESSION, now.minus(1, ChronoUnit.DAYS));
        em.flush();
        em.clear();

        List<Long> ids = listingEventRepository.findImpressedPropertyIds(owner.getId(), now.minus(7, ChronoUnit.DAYS));

        assertEquals(Set.of(seen.getId(), seenTwice.getId()), new HashSet<>(ids));
        assertEquals(2, ids.size());
    }

    @Test
    @DisplayName("deleting a property removes its events at the database level")
    void deletingProperty_cascadesToEvents() {
        Property p = listing("doomed");
        event(p, ListingEventType.CLICK, Instant.now());
        em.flush();
        em.clear();

        em.getEntityManager().createQuery("DELETE FROM Property p WHERE p.id = :id")
                .setParameter("id", p.getId())
                .executeUpdate();
        em.clear();

        assertEquals(0, listingEventRepository.count());
    }

    @Test
    @DisplayName("source round-trips through the database, and an event without one reads back as null")
    void source_roundTrips() {
        Property p = listing("p");
        em.persist(new ListingEvent(p, null, "device-1", ListingEventType.IMPRESSION, Instant.now(),
                ListingEventSource.HOME_NEARBY));
        em.persist(new ListingEvent(p, null, "device-2", ListingEventType.CLICK, Instant.now()));
        em.flush();
        em.clear();

        Map<String, String> sourceByDevice = listingEventRepository.findAll().stream()
                .collect(Collectors.toMap(ListingEvent::getAnonymousId,
                        e -> String.valueOf(e.getSource())));

        assertEquals("HOME_NEARBY", sourceByDevice.get("device-1"));
        assertEquals("null", sourceByDevice.get("device-2"));
    }

    @Test
    @DisplayName("constructor rejects an event with no actor")
    void constructor_requiresAnActor() {
        Property p = listing("p");
        assertThrows(IllegalArgumentException.class,
                () -> new ListingEvent(p, null, "  ", ListingEventType.CLICK, Instant.now()));
    }

    @Test
    @DisplayName("constructor rejects an over-long anonymous id instead of failing at the database")
    void constructor_rejectsOverlongAnonymousId() {
        Property p = listing("p");
        String tooLong = "x".repeat(ListingEvent.ANONYMOUS_ID_MAX_LENGTH + 1);
        assertThrows(IllegalArgumentException.class,
                () -> new ListingEvent(p, null, tooLong, ListingEventType.CLICK, Instant.now()));
    }
}
