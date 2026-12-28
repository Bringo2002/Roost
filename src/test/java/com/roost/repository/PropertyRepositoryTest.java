package com.roost.repository;

import com.roost.model.ListingRankScore;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.testsupport.SharedPostgres;
import com.roost.util.EmailNormalizer;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.Sort;
import org.testcontainers.containers.PostgreSQLContainer;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration tests for the queries behind GET /api/v2/properties/my-listings,
 * run against a real PostgreSQL (Testcontainers) per CLAUDE.md -- JPQL with
 * CASE/ORDER BY/JOIN FETCH is exactly the kind of thing an H2 or mocked test
 * would pass while Postgres rejects it.
 *
 * spring.sql.init.mode=never: the app's data.sql seed script is not part of
 * what's under test and must not run against this throwaway database.
 */
@DataJpaTest(properties = "spring.sql.init.mode=never")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class PropertyRepositoryTest {

    @ServiceConnection
    static PostgreSQLContainer<?> postgres = SharedPostgres.container();

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private TestEntityManager em;

    private User owner;
    private User otherOwner;

    @BeforeEach
    void setUp() {
        owner = persistUser("owner");
        otherOwner = persistUser("other");
    }

    private User persistUser(String prefix) {
        User u = new User();
        u.setName(prefix);
        u.setEmail(EmailNormalizer.normalize(prefix + "+" + System.nanoTime() + "@example.com"));
        u.setPassword("hashed-password");
        u.setRole(Role.LANDLORD);
        return em.persist(u);
    }

    /** Persists a listing and returns it (id assigned). */
    private Property listing(User o, String title, String status, boolean available, boolean verified) {
        Property p = new Property();
        p.setTitle(title);
        p.setDescription("desc");
        p.setLocation("Nairobi");
        p.setPrice(10000);
        p.setBedrooms(1);
        p.setType("RENTAL");
        p.setLandlordPhone("+254700000000");
        p.setStatus(status);
        p.setAvailable(available);
        p.setVerified(verified);
        p.setOwner(o);
        return em.persist(p);
    }

    private void flushAndClear() {
        em.flush();
        em.clear();
    }

    private List<String> titles(List<Property> list) {
        return list.stream().map(Property::getTitle).toList();
    }

    private List<String> titles(Slice<Property> slice) {
        return slice.getContent().stream().map(Property::getTitle).toList();
    }

    /** published-available x2, published-rented x1, draft x2 (one older, one newer). */
    private void seedMixedListings() {
        listing(owner, "pub-1", "PUBLISHED", true, true);
        listing(owner, "draft-old", "DRAFT", true, false);
        listing(owner, "rented-1", "PUBLISHED", false, false);
        listing(owner, "pub-2", "PUBLISHED", true, false);
        listing(owner, "draft-new", "DRAFT", true, false);
        // Someone else's listing must never show up in this owner's results.
        listing(otherOwner, "not-mine", "PUBLISHED", true, true);
        flushAndClear();
    }

    @Test
    @DisplayName("filterProperties keeps unavailable listings, after the available ones, whatever the sort")
    void filterPropertiesRanksUnavailableLast() {
        listing(owner, "rented-cheap", "PUBLISHED", false, false).setPrice(5000);
        listing(owner, "open-dear", "PUBLISHED", true, false).setPrice(20000);
        listing(owner, "open-cheap", "PUBLISHED", true, false).setPrice(8000);
        listing(owner, "draft", "DRAFT", true, false);
        flushAndClear();

        List<Property> result = propertyRepository.filterProperties(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null,
                PageRequest.of(0, 20, org.springframework.data.domain.Sort.by("price")));

        assertEquals(List.of("open-cheap", "open-dear", "rented-cheap"), titles(result));
    }

    @Test
    @DisplayName("ALL returns every one of the owner's listings, drafts first then newest first")
    void allFilterOrdersDraftsFirstThenNewestFirst() {
        seedMixedListings();

        Slice<Property> result =
                propertyRepository.findOwnerListingsPage(owner, "ALL", PageRequest.of(0, 20));

        assertEquals(
                List.of("draft-new", "draft-old", "pub-2", "rented-1", "pub-1"),
                titles(result));
        assertFalse(result.hasNext());
    }

    @Test
    @DisplayName("PUBLISHED returns only published listings that are still available")
    void publishedFilterExcludesRentedAndDrafts() {
        seedMixedListings();

        Slice<Property> result =
                propertyRepository.findOwnerListingsPage(owner, "PUBLISHED", PageRequest.of(0, 20));

        assertEquals(List.of("pub-2", "pub-1"), titles(result));
    }

    @Test
    @DisplayName("DRAFT returns only drafts")
    void draftFilterReturnsOnlyDrafts() {
        seedMixedListings();

        Slice<Property> result =
                propertyRepository.findOwnerListingsPage(owner, "DRAFT", PageRequest.of(0, 20));

        assertEquals(List.of("draft-new", "draft-old"), titles(result));
    }

    @Test
    @DisplayName("RENTED returns every unavailable listing")
    void rentedFilterReturnsUnavailableListings() {
        seedMixedListings();

        Slice<Property> result =
                propertyRepository.findOwnerListingsPage(owner, "RENTED", PageRequest.of(0, 20));

        assertEquals(List.of("rented-1"), titles(result));
    }

    @Test
    @DisplayName("an unrecognised filter matches nothing rather than leaking rows")
    void unknownFilterMatchesNothing() {
        seedMixedListings();

        Slice<Property> result =
                propertyRepository.findOwnerListingsPage(owner, "BOGUS", PageRequest.of(0, 20));

        assertTrue(result.getContent().isEmpty());
    }

    @Test
    @DisplayName("paging walks the whole list exactly once with no overlap, and hasNext is accurate")
    void pagingCoversEveryRowOnceAndReportsHasNext() {
        for (int i = 0; i < 7; i++) {
            listing(owner, "pub-" + i, "PUBLISHED", true, false);
        }
        flushAndClear();

        List<String> seen = new ArrayList<>();
        Set<String> unique = new HashSet<>();
        int page = 0;
        Slice<Property> slice;
        do {
            slice = propertyRepository.findOwnerListingsPage(owner, "ALL", PageRequest.of(page, 3));
            assertTrue(slice.getContent().size() <= 3);
            for (String t : titles(slice)) {
                seen.add(t);
                unique.add(t);
            }
            // hasNext must be false exactly on the last page (3 + 3 + 1).
            assertEquals(page < 2, slice.hasNext(), "hasNext wrong on page " + page);
            page++;
        } while (slice.hasNext());

        assertEquals(7, seen.size());
        assertEquals(7, unique.size(), "a row appeared on more than one page");
        assertEquals(3, page);
    }

    @Test
    @DisplayName("counts cover ALL the owner's listings, match each filter's predicate, and ignore other owners")
    void countsMatchFilterPredicates() {
        seedMixedListings();

        PropertyRepository.OwnerListingCounts counts = propertyRepository.countOwnerListings(owner);

        assertEquals(5L, counts.getTotal());
        assertEquals(2L, counts.getDrafts());
        assertEquals(2L, counts.getAvailable());
        assertEquals(1L, counts.getRented());
        assertEquals(1L, counts.getVerified());

        // The badge on each chip must equal the number of rows that chip lists.
        assertEquals(counts.getAvailable().intValue(),
                propertyRepository.findOwnerListingsPage(owner, "PUBLISHED", PageRequest.of(0, 50)).getContent().size());
        assertEquals(counts.getDrafts().intValue(),
                propertyRepository.findOwnerListingsPage(owner, "DRAFT", PageRequest.of(0, 50)).getContent().size());
        assertEquals(counts.getRented().intValue(),
                propertyRepository.findOwnerListingsPage(owner, "RENTED", PageRequest.of(0, 50)).getContent().size());
    }

    @Test
    @DisplayName("an owner with no listings gets a zero/null-safe count row, not an exception")
    void countsForOwnerWithNoListings() {
        flushAndClear();

        PropertyRepository.OwnerListingCounts counts = propertyRepository.countOwnerListings(owner);

        assertEquals(0L, counts.getTotal());
        // SUM over zero rows is NULL in SQL; callers must treat null as 0.
        assertTrue(counts.getDrafts() == null || counts.getDrafts() == 0L);
    }

    /**
     * Runs one cold page fetch and returns how many SQL statements it cost,
     * touching everything the slim DTO reads (including the fetch-joined owner).
     */
    private long statementsForPageOfSize(int size) {
        em.clear();
        SessionFactory sf = em.getEntityManager().getEntityManagerFactory().unwrap(SessionFactory.class);
        Statistics stats = sf.getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        Slice<Property> slice = propertyRepository.findOwnerListingsPage(owner, "ALL", PageRequest.of(0, size));
        for (Property p : slice.getContent()) {
            p.getTitle();
            p.getOwner().getEmail();
        }
        return stats.getPrepareStatementCount();
    }

    @Test
    @DisplayName("statements per page are constant -- they do not grow with page size (no per-row lookups)")
    void statementCountDoesNotGrowWithPageSize() {
        for (int i = 0; i < 15; i++) {
            listing(owner, "pub-" + i, "PUBLISHED", true, false);
        }
        flushAndClear();

        long forThree = statementsForPageOfSize(3);
        long forFifteen = statementsForPageOfSize(15);

        // A per-row lookup (the N+1 this guards against) would make the
        // 15-row page cost ~12 more statements than the 3-row page.
        assertEquals(forThree, forFifteen,
                "statement count changed with page size (3 rows: " + forThree
                        + ", 15 rows: " + forFifteen + ") -- an N+1 crept in");

        // Expected: 1 for the page itself + 1 for the owner's EAGER
        // User.savedPropertyIds collection, which loads once per distinct
        // owner (i.e. once per page), not once per row. Anything above 2
        // means something new is being loaded.
        assertTrue(forFifteen <= 2,
                "expected at most 2 statements per page (page + owner's saved ids), got " + forFifteen);
    }

    // ─── Public listing queries: owner fetch-join + @BatchSize collections ───
    //
    // The queries below back the public feed, search/filter, nearby, and
    // saved-properties endpoints. Every one of them is mapped through
    // PropertyResponseDto, which reads both p.getOwner() (a plain @ManyToOne,
    // EAGER by default) and several @ElementCollection fields (imageUrls,
    // customAmenities, riskFlags, documentUrls). Before the N+1 fix, each of
    // those was a separate query per row; see Property.java (@BatchSize) and
    // PropertyRepository.java (fetch-joined/`@EntityGraph`'d owner).

    /** A published, available listing with an owner, two image URLs, and
     *  one custom amenity -- enough for a DTO conversion to touch both the
     *  fetch-joined association and a @BatchSize'd collection. */
    private Property publishedListingWithOwnerAndCollections(User o, String title) {
        Property p = listing(o, title, "PUBLISHED", true, false);
        p.setImageUrls(List.of(title + "-img1.jpg", title + "-img2.jpg"));
        p.setCustomAmenities(List.of("Backup generator"));
        return p;
    }

    /** Same as above, but also pinned near Nairobi CBD for the distance
     *  queries (findNearby, *SortedByDistance). */
    private Property publishedListingNearNairobi(User o, String title, double latOffset, double lngOffset) {
        Property p = publishedListingWithOwnerAndCollections(o, title);
        p.setLatitude(-1.2921 + latOffset);
        p.setLongitude(36.8219 + lngOffset);
        return p;
    }

    /** Runs [query], touching owner + every @ElementCollection PropertyResponseDto
     *  reads on each result, and returns how many SQL statements that cost. */
    private long statementsFor(java.util.function.Supplier<List<Property>> query) {
        em.clear();
        SessionFactory sf = em.getEntityManager().getEntityManagerFactory().unwrap(SessionFactory.class);
        Statistics stats = sf.getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();

        List<Property> results = query.get();
        for (Property p : results) {
            if (p.getOwner() != null) {
                p.getOwner().getEmail();
            }
            p.getImageUrls().size();
            p.getCustomAmenities().size();
            p.getRiskFlags().size();
            p.getDocumentUrls().size();
        }
        return stats.getPrepareStatementCount();
    }

    @Test
    @DisplayName("findByStatusPublishedPaged: owner is fetch-joined, no per-row owner query")
    void findByStatusPublishedPaged_fetchJoinsOwner() {
        for (int i = 0; i < 10; i++) publishedListingWithOwnerAndCollections(owner, "pub-" + i);
        flushAndClear();

        long statements = statementsFor(
                () -> propertyRepository.findByStatusPublishedPaged(PageRequest.of(0, 10)));

        // 1 for the page + up to a few for the @BatchSize'd collections
        // (each distinct collection type batches in one query regardless
        // of row count) -- nowhere near 10 rows x 5 fields if this regressed.
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    @Test
    @DisplayName("findByOwnerIdAndStatusPublishedPaged (host profile): only that owner's PUBLISHED listings, fetch-joins owner")
    void findByOwnerIdAndStatusPublishedPaged_scopesToOwnerAndPublishedOnly() {
        for (int i = 0; i < 10; i++) publishedListingWithOwnerAndCollections(owner, "pub-" + i);
        listing(owner, "draft", "DRAFT", true, false);
        listing(otherOwner, "not-mine", "PUBLISHED", true, true);
        flushAndClear();

        long statements = statementsFor(
                () -> propertyRepository.findByOwnerIdAndStatusPublishedPaged(owner.getId(), PageRequest.of(0, 10)));

        List<Property> results =
                propertyRepository.findByOwnerIdAndStatusPublishedPaged(owner.getId(), PageRequest.of(0, 10));
        assertEquals(10, results.size());
        assertTrue(results.stream().allMatch(p -> p.getOwner().getId().equals(owner.getId())));
        assertTrue(results.stream().noneMatch(p -> p.getTitle().equals("draft")),
                "a draft listing must never appear on another visitor's view of this owner's profile");
        assertTrue(results.stream().noneMatch(p -> p.getTitle().equals("not-mine")));
        // Same bound/reasoning as findByStatusPublishedPaged_fetchJoinsOwner:
        // owner is fetch-joined, so this stays small instead of growing
        // with row count.
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    @Test
    @DisplayName("filterProperties (paginated): returns only matching rows and does not N+1")
    void filterProperties_paginated_matchesAndDoesNotGrow() {
        for (int i = 0; i < 10; i++) {
            Property p = publishedListingWithOwnerAndCollections(owner, "flat-" + i);
            p.setHouseType("APARTMENT");
            p.setBedrooms(2);
        }
        Property studio = publishedListingWithOwnerAndCollections(owner, "studio");
        studio.setHouseType("APARTMENT");
        studio.setBedrooms(0);
        Property house = publishedListingWithOwnerAndCollections(owner, "house");
        house.setHouseType("HOUSE");
        house.setBedrooms(3);
        flushAndClear();

        long statements = statementsFor(() -> propertyRepository.filterProperties(
                "APARTMENT", null, null, 2, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null,
                PageRequest.of(0, 20)));
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);

        // houseType=APARTMENT, bedrooms>=2 -- matches the 10 flats, not the
        // 0-bedroom studio (wrong bedroom count) or the house (wrong type).
        List<Property> results = propertyRepository.filterProperties(
                "APARTMENT", null, null, 2, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null,
                PageRequest.of(0, 20));
        assertEquals(10, results.size());
        assertTrue(results.stream().noneMatch(p -> p.getTitle().equals("studio")));
        assertTrue(results.stream().noneMatch(p -> p.getTitle().equals("house")));
    }

    @Test
    @DisplayName("findNearby: only returns listings within the radius, fetch-joins owner")
    void findNearby_returnsOnlyWithinRadiusAndDoesNotN1() {
        // ~1km north of CBD -- inside a 5km radius.
        publishedListingNearNairobi(owner, "close", 0.009, 0);
        // ~50km away -- outside a 5km radius.
        publishedListingNearNairobi(owner, "far", 0.45, 0);
        flushAndClear();

        long statements = statementsFor(() -> findNearbyNairobi(5, PageRequest.of(0, 50)));

        List<Property> results = findNearbyNairobi(5, PageRequest.of(0, 50));

        assertEquals(List.of("close"), results.stream().map(Property::getTitle).toList());
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    /** findNearby (paged) around Nairobi CBD, computing the bounding box the
     *  way PropertyService.getNearby does. */
    private List<Property> findNearbyNairobi(double radiusKm, Pageable pageable) {
        double lat = -1.2921, lng = 36.8219;
        double latDelta = radiusKm / 111.0;
        double lngDelta = radiusKm / (111.0 * Math.cos(Math.toRadians(lat)));
        return propertyRepository.findNearby(
                lat, lng, radiusKm,
                lat - latDelta, lat + latDelta,
                lng - lngDelta, lng + lngDelta,
                pageable);
    }

    @Test
    @DisplayName("findNearby (paged): returns nearest-first pages without repeating or skipping a listing")
    void findNearbyPaged_pagesNearestFirst() {
        // ~1km, ~2km and ~3km north of CBD, all inside a 5km radius. Saved
        // farthest-first so the order can't just be insertion order.
        publishedListingNearNairobi(owner, "three-km", 0.027, 0);
        publishedListingNearNairobi(owner, "one-km", 0.009, 0);
        publishedListingNearNairobi(owner, "two-km", 0.018, 0);
        flushAndClear();

        assertEquals(List.of("one-km", "two-km"), titles(findNearbyNairobi(5, PageRequest.of(0, 2))));
        assertEquals(List.of("three-km"), titles(findNearbyNairobi(5, PageRequest.of(1, 2))));
        assertEquals(List.<String>of(), titles(findNearbyNairobi(5, PageRequest.of(2, 2))));
    }

    @Test
    @DisplayName("findNearby (paged): listings at the same distance keep a stable order across pages")
    void findNearbyPaged_equalDistanceOrdersById() {
        publishedListingNearNairobi(owner, "twin-a", 0.009, 0);
        publishedListingNearNairobi(owner, "twin-b", 0.009, 0);
        flushAndClear();

        assertEquals(List.of("twin-a"), titles(findNearbyNairobi(5, PageRequest.of(0, 1))));
        assertEquals(List.of("twin-b"), titles(findNearbyNairobi(5, PageRequest.of(1, 1))));
    }

    @Test
    @DisplayName("findNearby (paged): statement count does not grow with the page size")
    void findNearbyPaged_doesNotN1() {
        for (int i = 0; i < 6; i++) {
            publishedListingNearNairobi(owner, "n-" + i, 0.001 * (i + 1), 0);
        }
        flushAndClear();

        long statements = statementsFor(() -> findNearbyNairobi(5, PageRequest.of(0, 6)));

        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    @Test
    @DisplayName("findByOwnerOrderByIdDesc (my-listings): fetch-joins owner, newest first")
    void findByOwnerOrderByIdDesc_fetchJoinsOwnerNewestFirst() {
        for (int i = 0; i < 8; i++) publishedListingWithOwnerAndCollections(owner, "l-" + i);
        publishedListingWithOwnerAndCollections(otherOwner, "not-mine");
        flushAndClear();

        long statements = statementsFor(() -> propertyRepository.findByOwnerOrderByIdDesc(owner));

        List<Property> results = propertyRepository.findByOwnerOrderByIdDesc(owner);
        assertEquals(8, results.size());
        assertTrue(results.stream().noneMatch(p -> p.getTitle().equals("not-mine")));
        assertEquals("l-7", results.get(0).getTitle(), "expected newest (highest id) first");
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    @Test
    @DisplayName("findByIdIn (saved properties): fetch-joins owner, does not N+1 across many ids")
    void findByIdIn_fetchJoinsOwnerAndDoesNotN1() {
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            ids.add(publishedListingWithOwnerAndCollections(owner, "saved-" + i).getId());
        }
        flushAndClear();

        long statements = statementsFor(() -> propertyRepository.findByIdIn(ids));

        assertEquals(12, propertyRepository.findByIdIn(ids).size());
        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    @Test
    @DisplayName("findExistingIds: returns only ids that exist, ignoring unknown ones")
    void findExistingIds_returnsOnlyExistingIds() {
        Property a = publishedListingWithOwnerAndCollections(owner, "exists-a");
        Property b = publishedListingWithOwnerAndCollections(owner, "exists-b");
        flushAndClear();

        List<Long> found = propertyRepository.findExistingIds(List.of(a.getId(), b.getId(), -1L));

        assertEquals(Set.of(a.getId(), b.getId()), new HashSet<>(found));
    }

    @Test
    @DisplayName("findRankingInputs: only published, available listings, with the attributes the formula reads")
    void findRankingInputs_onlyVisibleListings() {
        Property visible = listing(owner, "visible", "PUBLISHED", true, true);
        visible.setPhotoApproved(true);
        visible.setGpsVerified(true);
        visible.setCommunityVerified(false);
        listing(owner, "draft", "DRAFT", true, true);
        listing(owner, "rented", "PUBLISHED", false, true);
        flushAndClear();

        List<PropertyRepository.RankingInput> inputs = propertyRepository.findRankingInputs();

        assertEquals(1, inputs.size());
        PropertyRepository.RankingInput in = inputs.get(0);
        assertEquals(visible.getId(), in.getId());
        assertTrue(in.getPhotoApproved());
        assertTrue(in.getVerified());
        assertTrue(in.getGpsVerified());
        assertFalse(in.getCommunityVerified());
        assertTrue(in.getListedAt() != null);
    }

    @Test
    @DisplayName("countRiskFlagsOfPublished: counts per visible listing, omits listings with none and hidden ones")
    void countRiskFlagsOfPublished_countsPerVisibleListing() {
        Property flagged = listing(owner, "flagged", "PUBLISHED", true, false);
        flagged.getRiskFlags().add("PRICE_ANOMALY");
        flagged.getRiskFlags().add("DUPLICATE_PHOTOS");
        listing(owner, "clean", "PUBLISHED", true, false);
        Property hidden = listing(owner, "hidden-flagged", "DRAFT", true, false);
        hidden.getRiskFlags().add("PRICE_ANOMALY");
        flushAndClear();

        List<PropertyRepository.RiskFlagCount> counts = propertyRepository.countRiskFlagsOfPublished();

        assertEquals(1, counts.size());
        assertEquals(flagged.getId(), counts.get(0).getPropertyId());
        assertEquals(2L, counts.get(0).getFlagCount());
    }

    @Test
    @DisplayName("filterPropertiesRecommended: highest stored score first, unscored listings ordered by the supplied default, ties newest-first")
    void filterPropertiesRecommended_ordersByScore() {
        Property low = listing(owner, "low", "PUBLISHED", true, false);
        Property high = listing(owner, "high", "PUBLISHED", true, false);
        Property unscored = listing(owner, "unscored", "PUBLISHED", true, false);
        Property tieOld = listing(owner, "tie-old", "PUBLISHED", true, false);
        Property tieNew = listing(owner, "tie-new", "PUBLISHED", true, false);
        em.persist(new ListingRankScore(low, 0.10, 0.0, Instant.now()));
        em.persist(new ListingRankScore(high, 0.90, 0.0, Instant.now()));
        em.persist(new ListingRankScore(tieOld, 0.50, 0.0, Instant.now()));
        em.persist(new ListingRankScore(tieNew, 0.50, 0.0, Instant.now()));
        flushAndClear();

        List<Property> result = propertyRepository.filterPropertiesRecommended(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, 0.30, PageRequest.of(0, 10));

        assertEquals(
                List.of(high.getId(), tieNew.getId(), tieOld.getId(), unscored.getId(), low.getId()),
                result.stream().map(Property::getId).toList());
    }

    @Test
    @DisplayName("filterPropertiesRecommended: still applies filters and search tokens, and pages without overlap")
    void filterPropertiesRecommended_filtersAndPages() {
        Property a = listing(owner, "sunny studio", "PUBLISHED", true, true);
        Property b = listing(owner, "sunny loft", "PUBLISHED", true, true);
        Property c = listing(owner, "sunny flat", "PUBLISHED", true, true);
        Property unverified = listing(owner, "sunny shack", "PUBLISHED", true, false);
        Property draft = listing(owner, "sunny draft", "DRAFT", true, true);
        listing(owner, "gloomy cellar", "PUBLISHED", true, true);
        em.persist(new ListingRankScore(a, 0.9, 0.0, Instant.now()));
        em.persist(new ListingRankScore(b, 0.8, 0.0, Instant.now()));
        em.persist(new ListingRankScore(c, 0.7, 0.0, Instant.now()));
        em.persist(new ListingRankScore(unverified, 0.99, 0.0, Instant.now()));
        flushAndClear();

        List<Property> page0 = propertyRepository.filterPropertiesRecommended(
                null, null, null, null, null, null, null, null, null, true,
                "sunny", null, null, null, null, null,
                null, null, null, null, 0.30, PageRequest.of(0, 2));
        List<Property> page1 = propertyRepository.filterPropertiesRecommended(
                null, null, null, null, null, null, null, null, null, true,
                "sunny", null, null, null, null, null,
                null, null, null, null, 0.30, PageRequest.of(1, 2));

        assertEquals(List.of(a.getId(), b.getId()), page0.stream().map(Property::getId).toList());
        assertEquals(List.of(c.getId()), page1.stream().map(Property::getId).toList());
        assertFalse(page0.stream().anyMatch(x -> x.getId().equals(draft.getId())));
    }

    // ── filterProperties / filterPropertiesRecommended: sort and area bounds ─

    /** Bounds of the given radius around Nairobi CBD: {minLat, maxLat, minLng, maxLng}. */
    private static Double[] nairobiBounds(double radiusKm) {
        double lat = -1.2921, lng = 36.8219;
        double latDelta = radiusKm / 111.0;
        double lngDelta = radiusKm / (111.0 * Math.cos(Math.toRadians(lat)));
        return new Double[] {lat - latDelta, lat + latDelta, lng - lngDelta, lng + lngDelta};
    }

    private List<Property> filterWith(Double[] bounds, Pageable pageable) {
        return propertyRepository.filterProperties(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                bounds[0], bounds[1], bounds[2], bounds[3], pageable);
    }

    @Test
    @DisplayName("filterProperties: orders by the Sort the caller supplies, ties broken by the id in it")
    void filterProperties_ordersByCallersSort() {
        Property cheapOld = listing(owner, "cheap-old", "PUBLISHED", true, false);
        Property cheapNew = listing(owner, "cheap-new", "PUBLISHED", true, false);
        Property mid = listing(owner, "mid", "PUBLISHED", true, false);
        Property pricey = listing(owner, "pricey", "PUBLISHED", true, false);
        cheapOld.setPrice(10000);
        cheapNew.setPrice(10000);
        mid.setPrice(20000);
        pricey.setPrice(30000);
        flushAndClear();
        Double[] noBounds = {null, null, null, null};
        Sort idDesc = Sort.by(Sort.Direction.DESC, "id");

        assertEquals(List.of("cheap-new", "cheap-old", "mid", "pricey"),
                titles(filterWith(noBounds, PageRequest.of(0, 10,
                        Sort.by(Sort.Direction.ASC, "price").and(idDesc)))));
        assertEquals(List.of("pricey", "mid", "cheap-new", "cheap-old"),
                titles(filterWith(noBounds, PageRequest.of(0, 10,
                        Sort.by(Sort.Direction.DESC, "price").and(idDesc)))));
        assertEquals(List.of("pricey", "mid", "cheap-new", "cheap-old"),
                titles(filterWith(noBounds, PageRequest.of(0, 10, idDesc))));
    }

    @Test
    @DisplayName("filterProperties: a price sort pages without overlap")
    void filterProperties_priceSortPages() {
        for (int i = 1; i <= 5; i++) {
            listing(owner, "p" + i, "PUBLISHED", true, false).setPrice(i * 1000);
        }
        flushAndClear();
        Double[] noBounds = {null, null, null, null};
        Sort byPrice = Sort.by(Sort.Direction.ASC, "price").and(Sort.by(Sort.Direction.DESC, "id"));

        assertEquals(List.of("p1", "p2"), titles(filterWith(noBounds, PageRequest.of(0, 2, byPrice))));
        assertEquals(List.of("p3", "p4"), titles(filterWith(noBounds, PageRequest.of(1, 2, byPrice))));
        assertEquals(List.of("p5"), titles(filterWith(noBounds, PageRequest.of(2, 2, byPrice))));
    }

    @Test
    @DisplayName("filterProperties + bounds: keeps listings inside the area, drops far and ungeocoded ones")
    void filterProperties_areaBounds() {
        publishedListingNearNairobi(owner, "near", 0.009, 0);
        publishedListingNearNairobi(owner, "far", 0.45, 0);
        listing(owner, "ungeocoded", "PUBLISHED", true, false);
        flushAndClear();
        Sort idAsc = Sort.by(Sort.Direction.ASC, "id");

        assertEquals(List.of("near"),
                titles(filterWith(nairobiBounds(5), PageRequest.of(0, 10, idAsc))));
        assertEquals(List.of("near", "far", "ungeocoded"),
                titles(filterWith(new Double[] {null, null, null, null}, PageRequest.of(0, 10, idAsc))),
                "without bounds nothing is dropped, including listings with no coordinates");
    }

    @Test
    @DisplayName("filterPropertiesRecommended + bounds: ranks by score inside the area only")
    void filterPropertiesRecommended_areaBounds() {
        Property nearLow = publishedListingNearNairobi(owner, "near-low", 0.009, 0);
        Property nearHigh = publishedListingNearNairobi(owner, "near-high", 0.018, 0);
        Property farTop = publishedListingNearNairobi(owner, "far-top", 0.45, 0);
        em.persist(new ListingRankScore(nearLow, 0.10, 0.0, Instant.now()));
        em.persist(new ListingRankScore(nearHigh, 0.50, 0.0, Instant.now()));
        em.persist(new ListingRankScore(farTop, 0.99, 0.0, Instant.now()));
        flushAndClear();

        Double[] b = nairobiBounds(5);
        List<Property> bounded = propertyRepository.filterPropertiesRecommended(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                b[0], b[1], b[2], b[3], 0.30, PageRequest.of(0, 10));
        List<Property> unbounded = propertyRepository.filterPropertiesRecommended(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, 0.30, PageRequest.of(0, 10));

        assertEquals(List.of("near-high", "near-low"), titles(bounded),
                "the far listing has the top score but is outside the area");
        assertEquals(List.of("far-top", "near-high", "near-low"), titles(unbounded));
    }

    // ── filterPropertiesSortedByDistance + bounding-box tests ───────────────

    /** Helper: calls filterPropertiesSortedByDistance with bounding-box params
     *  computed around Nairobi CBD at the given radius. All typed filters and
     *  search tokens are null (match-everything). */
    private List<Property> filterSortedByDistanceNairobi(double bboxRadiusKm, Pageable pageable) {
        double lat = -1.2921, lng = 36.8219;
        double latDelta = bboxRadiusKm / 111.0;
        double lngDelta = bboxRadiusKm / (111.0 * Math.cos(Math.toRadians(lat)));
        return propertyRepository.filterPropertiesSortedByDistance(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                lat, lng,
                lat - latDelta, lat + latDelta,
                lng - lngDelta, lng + lngDelta,
                pageable);
    }

    /** Same but with null bounding box (unbounded). */
    private List<Property> filterSortedByDistanceNairobiUnbounded(Pageable pageable) {
        double lat = -1.2921, lng = 36.8219;
        return propertyRepository.filterPropertiesSortedByDistance(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                lat, lng,
                null, null, null, null,
                pageable);
    }

    @Test
    @DisplayName("filterSortedByDistance + bbox: includes nearby, excludes distant, distance-ordered")
    void filterSortedByDistance_boundingBox_includesNearbyExcludesFar() {
        // ~1km north -- inside a 5km bbox
        publishedListingNearNairobi(owner, "close-one", 0.009, 0);
        // ~2km north -- inside a 5km bbox
        publishedListingNearNairobi(owner, "close-two", 0.018, 0);
        // ~50km away -- outside a 5km bbox
        publishedListingNearNairobi(owner, "far", 0.45, 0);
        flushAndClear();

        List<Property> results = filterSortedByDistanceNairobi(5, PageRequest.of(0, 50));

        assertEquals(List.of("close-one", "close-two"), titles(results),
                "bounding box should exclude the distant listing and sort nearest-first");
    }

    @Test
    @DisplayName("filterSortedByDistance + null bbox: includes all geocoded listings (unbounded)")
    void filterSortedByDistance_nullBBox_includesAll() {
        publishedListingNearNairobi(owner, "near", 0.009, 0);
        publishedListingNearNairobi(owner, "far", 0.45, 0);
        flushAndClear();

        List<Property> results = filterSortedByDistanceNairobiUnbounded(PageRequest.of(0, 50));

        assertEquals(List.of("near", "far"), titles(results),
                "null bounding box should include all geocoded listings, nearest-first");
    }

    @Test
    @DisplayName("filterSortedByDistance + bbox: stable pagination -- no repeats or skips across pages")
    void filterSortedByDistance_boundingBox_stablePagination() {
        // Three listings at increasing distances, all inside a generous bbox
        publishedListingNearNairobi(owner, "one-km", 0.009, 0);
        publishedListingNearNairobi(owner, "two-km", 0.018, 0);
        publishedListingNearNairobi(owner, "three-km", 0.027, 0);
        flushAndClear();

        assertEquals(List.of("one-km", "two-km"),
                titles(filterSortedByDistanceNairobi(50, PageRequest.of(0, 2))));
        assertEquals(List.of("three-km"),
                titles(filterSortedByDistanceNairobi(50, PageRequest.of(1, 2))));
        assertEquals(List.<String>of(),
                titles(filterSortedByDistanceNairobi(50, PageRequest.of(2, 2))));
    }

    @Test
    @DisplayName("filterSortedByDistance + bbox: text search tokens still filter correctly")
    void filterSortedByDistance_boundingBox_textSearchWorks() {
        Property match = publishedListingNearNairobi(owner, "sunny kilimani studio", 0.009, 0);
        publishedListingNearNairobi(owner, "dark westlands flat", 0.009, 0);
        flushAndClear();

        double lat = -1.2921, lng = 36.8219;
        double latDelta = 50.0 / 111.0;
        double lngDelta = 50.0 / (111.0 * Math.cos(Math.toRadians(lat)));
        List<Property> results = propertyRepository.filterPropertiesSortedByDistance(
                null, null, null, null, null, null, null, null, null, null,
                "kilimani", null, null, null, null, null,
                lat, lng,
                lat - latDelta, lat + latDelta,
                lng - lngDelta, lng + lngDelta,
                PageRequest.of(0, 50));

        assertEquals(List.of(match.getId()), results.stream().map(Property::getId).toList(),
                "text search token should still filter within bounding-box results");
    }

    @Test
    @DisplayName("filterSortedByDistance + bbox: does not N+1 (statement count bounded)")
    void filterSortedByDistance_boundingBox_doesNotN1() {
        for (int i = 0; i < 6; i++) {
            publishedListingNearNairobi(owner, "d-" + i, 0.001 * (i + 1), 0);
        }
        flushAndClear();

        long statements = statementsFor(() -> filterSortedByDistanceNairobi(50, PageRequest.of(0, 6)));

        assertTrue(statements <= 6,
                "expected a small, row-count-independent number of statements, got " + statements);
    }

    // ── distance formula edge cases ─────────────────────────────────────────

    // A point whose old acos(cos*cos*cos + sin*sin) distance to ITSELF rounds
    // to just above 1.0 in double arithmetic (checked: 1.0000000000000002), so
    // Postgres rejected the query with "input is out of range". Roughly 6% of
    // coordinates around Nairobi behave like this.
    private static final double ROUNDING_LAT = -1.3994;
    private static final double ROUNDING_LNG = 36.8;

    private Property listingPinnedAt(String title, double lat, double lng) {
        Property p = publishedListingWithOwnerAndCollections(owner, title);
        p.setLatitude(lat);
        p.setLongitude(lng);
        return p;
    }

    @Test
    @DisplayName("findNearby: a search from the exact spot a listing is pinned finds it instead of failing")
    void findNearby_fromTheListingsOwnPin() {
        listingPinnedAt("right-here", ROUNDING_LAT, ROUNDING_LNG);
        listingPinnedAt("one-km-north", ROUNDING_LAT + 0.009, ROUNDING_LNG);
        flushAndClear();

        double latDelta = 5 / 111.0;
        double lngDelta = 5 / (111.0 * Math.cos(Math.toRadians(ROUNDING_LAT)));
        List<Property> results = propertyRepository.findNearby(
                ROUNDING_LAT, ROUNDING_LNG, 5,
                ROUNDING_LAT - latDelta, ROUNDING_LAT + latDelta,
                ROUNDING_LNG - lngDelta, ROUNDING_LNG + lngDelta,
                PageRequest.of(0, 10));

        assertEquals(List.of("right-here", "one-km-north"), titles(results));
    }

    @Test
    @DisplayName("filterPropertiesSortedByDistance: a search from the exact spot a listing is pinned finds it instead of failing")
    void filterSortedByDistance_fromTheListingsOwnPin() {
        listingPinnedAt("right-here", ROUNDING_LAT, ROUNDING_LNG);
        listingPinnedAt("one-km-north", ROUNDING_LAT + 0.009, ROUNDING_LNG);
        flushAndClear();

        List<Property> results = propertyRepository.filterPropertiesSortedByDistance(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                ROUNDING_LAT, ROUNDING_LNG,
                null, null, null, null,
                PageRequest.of(0, 10));

        assertEquals(List.of("right-here", "one-km-north"), titles(results));
    }

    @Test
    @DisplayName("findByStatusPublishedPagedSortedByDistance: from the exact spot a listing is pinned, that listing comes first")
    void feedSortedByDistance_fromTheListingsOwnPin() {
        listingPinnedAt("one-km-north", ROUNDING_LAT + 0.009, ROUNDING_LNG);
        listingPinnedAt("right-here", ROUNDING_LAT, ROUNDING_LNG);
        flushAndClear();

        double[] box = boxAround(ROUNDING_LAT, ROUNDING_LNG, 200);
        List<Property> results = propertyRepository.findByStatusPublishedPagedSortedByDistance(
                ROUNDING_LAT, ROUNDING_LNG, box[0], box[1], box[2], box[3], PageRequest.of(0, 10));

        assertEquals(List.of("right-here", "one-km-north"), titles(results));
    }

    @Test
    @DisplayName("findByStatusPublishedPagedSortedByDistance: nearest first, and a listing with no pin is kept, last")
    void feedSortedByDistance_ordersNearestFirstAndKeepsUnpinnedLast() {
        // Saved in scrambled order so the result can't just be insertion order.
        publishedListingNearNairobi(owner, "three-km", 0.027, 0);
        publishedListingWithOwnerAndCollections(owner, "no-pin");
        publishedListingNearNairobi(owner, "one-km", 0.009, 0);
        publishedListingNearNairobi(owner, "two-km", 0.018, 0);
        flushAndClear();

        double[] box = boxAround(-1.2921, 36.8219, 200);
        List<Property> results = propertyRepository.findByStatusPublishedPagedSortedByDistance(
                -1.2921, 36.8219, box[0], box[1], box[2], box[3], PageRequest.of(0, 10));

        assertEquals(List.of("one-km", "two-km", "three-km", "no-pin"), titles(results));
    }

    @Test
    @DisplayName("findByOwnerIdAndClientRequestId finds the owner's own listing for that key only")
    void findsAListingByOwnerAndRequestKey() {
        Property mine = listing(owner, "Mine", "DRAFT", true, false);
        mine.setClientRequestId("key-1");
        Property theirs = listing(otherOwner, "Theirs", "DRAFT", true, false);
        theirs.setClientRequestId("key-1");
        flushAndClear();

        assertEquals(mine.getId(),
                propertyRepository.findByOwnerIdAndClientRequestId(owner.getId(), "key-1").orElseThrow().getId());
        assertEquals(theirs.getId(),
                propertyRepository.findByOwnerIdAndClientRequestId(otherOwner.getId(), "key-1").orElseThrow().getId());
        assertTrue(propertyRepository.findByOwnerIdAndClientRequestId(owner.getId(), "key-2").isEmpty());
    }

    /** Lat/lng box the way PropertyService builds one, in km. */
    private double[] boxAround(double lat, double lng, double radiusKm) {
        double latDelta = radiusKm / 111.32;
        double cosLat = Math.max(Math.cos(Math.toRadians(lat)), 0.01);
        double lngDelta = radiusKm / (111.32 * cosLat);
        return new double[]{lat - latDelta, lat + latDelta, lng - lngDelta, lng + lngDelta};
    }

    private List<Property> fuzzyAround(double lat, double lng, String... tokens) {
        String[] t = new String[6];
        for (int i = 0; i < tokens.length && i < 6; i++) t[i] = tokens[i];
        double[] box = boxAround(lat, lng, 200);
        return propertyRepository.filterPropertiesFuzzy(
                null, null, null, null, null, null, null, null, null, null,
                t[0], t[1], t[2], t[3], t[4], t[5],
                box[0], box[1], box[2], box[3],
                PageRequest.of(0, 20));
    }

    private List<Property> searchAround(double lat, double lng, String... tokens) {
        String[] t = new String[6];
        for (int i = 0; i < tokens.length && i < 6; i++) t[i] = tokens[i];
        double[] box = boxAround(lat, lng, 200);
        return propertyRepository.filterPropertiesSortedByDistance(
                null, null, null, null, null, null, null, null, null, null,
                t[0], t[1], t[2], t[3], t[4], t[5],
                lat, lng, box[0], box[1], box[2], box[3],
                PageRequest.of(0, 20));
    }

    @Test
    @DisplayName("feed around a city leaves out listings pinned in another city")
    void feedAroundNairobiExcludesAPinnedDubaiListing() {
        publishedListingNearNairobi(owner, "local", 0.01, 0);
        Property dubai = publishedListingWithOwnerAndCollections(owner, "dubai-pin");
        dubai.setLatitude(25.2048);
        dubai.setLongitude(55.2708);
        dubai.setLocation("Dubai Marina");
        flushAndClear();

        double[] box = boxAround(-1.2921, 36.8219, 200);
        List<Property> results = propertyRepository.findByStatusPublishedPagedSortedByDistance(
                -1.2921, 36.8219, box[0], box[1], box[2], box[3], PageRequest.of(0, 20));

        assertEquals(List.of("local"), titles(results));
    }

    @Test
    @DisplayName("an explicit place search from another city still returns that place")
    void placeSearchEscapesTheBrowsingBox() {
        Property london = publishedListingWithOwnerAndCollections(owner, "Camden flat");
        london.setLatitude(51.5074);
        london.setLongitude(-0.1278);
        london.setLocation("Camden, London");
        london.setDescription("quiet street");

        Property dubai = publishedListingWithOwnerAndCollections(owner, "Sea view");
        dubai.setLatitude(25.2048);
        dubai.setLongitude(55.2708);
        dubai.setLocation("Dubai Marina");
        dubai.setDescription("waterfront");

        Property mentioned = publishedListingWithOwnerAndCollections(owner, "Abu Dhabi flat");
        mentioned.setLatitude(24.4539);
        mentioned.setLongitude(54.3773);
        mentioned.setLocation("Abu Dhabi");
        mentioned.setDescription("a weekend in dubai");
        flushAndClear();

        assertEquals(List.of("Sea view"), titles(searchAround(51.5074, -0.1278, "dubai")));
        assertEquals(List.of("Camden flat"), titles(searchAround(51.5074, -0.1278, "camden")));
        assertEquals(List.of(), titles(searchAround(51.5074, -0.1278, "wifi")));
    }

    @Test
    @DisplayName("a multi-word place matches in either word order, and both words are required")
    void placeWordsMatchInEitherOrderAndBothAreRequired() {
        Property dubai = publishedListingWithOwnerAndCollections(owner, "Sea view");
        dubai.setLatitude(25.2048);
        dubai.setLongitude(55.2708);
        dubai.setLocation("Dubai Marina");
        Property london = publishedListingWithOwnerAndCollections(owner, "Camden flat");
        london.setLatitude(51.54);
        london.setLongitude(-0.14);
        london.setLocation("Camden, London");
        london.setDescription("marina nearby");
        flushAndClear();

        assertEquals(List.of("Sea view"), titles(searchAround(51.5074, -0.1278, "marina", "dubai")));
        assertEquals(List.of(), titles(searchAround(51.5074, -0.1278, "marina", "kilimani")));
    }

    @Test
    @DisplayName("an exact title outranks a closer description mention")
    void exactTitleOutranksACloserDescriptionMention() {
        Property close = publishedListingNearNairobi(owner, "other", 0.001, 0);
        close.setDescription("notes about kilimani");
        Property named = publishedListingNearNairobi(owner, "kilimani", 0.05, 0);
        named.setDescription("quiet");
        flushAndClear();

        assertEquals(List.of("kilimani", "other"), titles(searchAround(-1.2921, 36.8219, "kilimani")));
    }

    @Test
    @DisplayName("a close typo matches the place, and an unrelated token does not")
    void typoMatchesThePlaceAndGarbageDoesNot() {
        Property named = publishedListingNearNairobi(owner, "Kilimani Heights", 0.01, 0);
        named.setLocation("Kilimani, Nairobi");
        flushAndClear();

        assertEquals(List.of(), titles(searchAround(-1.2921, 36.8219, "kilmani")));
        assertEquals(List.of("Kilimani Heights"), titles(fuzzyAround(-1.2921, 36.8219, "kilmani")));
        assertEquals(List.of(), titles(fuzzyAround(-1.2921, 36.8219, "zzzz")));
        assertEquals(List.of("Kilimani Heights"), titles(searchAround(-1.2921, 36.8219, "kili")));
    }

    @Test
    @DisplayName("a typo of a place name still finds that place from another country")
    void mistypedCityEscapesTheBrowsingBox() {
        Property nairobi = publishedListingWithOwnerAndCollections(owner, "Garden flat");
        nairobi.setLatitude(-1.2921);
        nairobi.setLongitude(36.8219);
        nairobi.setLocation("Kilimani, Nairobi");
        flushAndClear();

        // "kilmani" is one missing letter. A transposition in a five-letter
        // name scores too close to unrelated pairs to accept.
        assertEquals(List.of(), titles(searchAround(51.5074, -0.1278, "kilmani")));
        assertEquals(List.of("Garden flat"), titles(fuzzyAround(51.5074, -0.1278, "kilmani")));
    }

    @Test
    @DisplayName("relevance order pages without repeating or skipping")
    void relevanceOrderPagesWithoutOverlap() {
        publishedListingWithOwnerAndCollections(owner, "kilimani one");
        publishedListingWithOwnerAndCollections(owner, "kilimani two");
        publishedListingWithOwnerAndCollections(owner, "kilimani three");
        flushAndClear();

        List<Property> page0 = propertyRepository.filterPropertiesByRelevance(
                null, null, null, null, null, null, null, null, null, null,
                "kilimani", null, null, null, null, null,
                null, null, null, null, PageRequest.of(0, 2));
        List<Property> page1 = propertyRepository.filterPropertiesByRelevance(
                null, null, null, null, null, null, null, null, null, null,
                "kilimani", null, null, null, null, null,
                null, null, null, null, PageRequest.of(1, 2));

        assertEquals(2, page0.size());
        assertEquals(1, page1.size());
        assertTrue(java.util.Collections.disjoint(
                page0.stream().map(Property::getId).toList(),
                page1.stream().map(Property::getId).toList()));
        assertEquals(3, page0.size() + page1.size());
    }

    @Test
    @DisplayName("a wildcard character in a token does not match every listing")
    void likeWildcardTokenIsLiteral() {
        publishedListingWithOwnerAndCollections(owner, "ordinary");
        flushAndClear();

        List<Property> results = propertyRepository.filterProperties(
                null, null, null, null, null, null, null, null, null, null,
                "%", null, null, null, null, null,
                null, null, null, null, PageRequest.of(0, 20));

        assertEquals(List.of(), titles(results));
    }

    @Test
    @DisplayName("an impossible price range matches nothing")
    void conflictingPriceRangeMatchesNothing() {
        publishedListingNearNairobi(owner, "priced", 0.01, 0);
        flushAndClear();

        List<Property> results = propertyRepository.filterProperties(
                null, 50000.0, 1000.0, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null, null, null, PageRequest.of(0, 20));

        assertEquals(List.of(), titles(results));
    }

    @Test
    @DisplayName("token match stays selective as the published set grows")
    void tokenMatchTimingOnAFewHundredListings() throws Exception {
        for (int i = 0; i < 400; i++) {
            listing(owner, "listing-" + i, "PUBLISHED", true, false);
        }
        Property hit = listing(owner, "zzkilimaniqq heights", "PUBLISHED", true, false);
        flushAndClear();

        long start = System.nanoTime();
        List<Property> found = propertyRepository.filterProperties(
                null, null, null, null, null, null, null, null, null, null,
                "zzkilimaniqq", null, null, null, null, null,
                null, null, null, null, PageRequest.of(0, 20));
        long functionMs = (System.nanoTime() - start) / 1_000_000;
        assertEquals(List.of(hit.getId()), found.stream().map(Property::getId).toList());

        String functionPlan = explain("""
                EXPLAIN (ANALYZE, BUFFERS)
                SELECT id FROM properties
                WHERE status = 'PUBLISHED' AND available = true
                  AND roost_token_matches(title, building_name, location, description, house_type, nearby_facilities, 'zzkilimaniqq')
                """);
        long likeStart = System.nanoTime();
        em.getEntityManager().createNativeQuery("""
                SELECT id FROM properties
                WHERE status = 'PUBLISHED' AND available = true
                  AND lower(title) LIKE '%zzkilimaniqq%'
                """).getResultList();
        long likeMs = (System.nanoTime() - likeStart) / 1_000_000;
        String likePlan = explain("""
                EXPLAIN (ANALYZE, BUFFERS)
                SELECT id FROM properties
                WHERE status = 'PUBLISHED' AND available = true
                  AND lower(title) LIKE '%zzkilimaniqq%'
                """);

        String report = "functionQueryMs=" + functionMs
                + "\nlikeQueryMs=" + likeMs
                + "\n--- function plan ---\n" + functionPlan
                + "\n--- like plan ---\n" + likePlan + "\n";
        java.nio.file.Files.createDirectories(java.nio.file.Path.of("target"));
        java.nio.file.Files.writeString(java.nio.file.Path.of("target/search-bench.txt"), report);
        assertTrue(functionMs < 2000, report);
    }

    private String explain(String sql) {
        @SuppressWarnings("unchecked")
        List<Object> rows = em.getEntityManager().createNativeQuery(sql).getResultList();
        return rows.stream().map(Object::toString).reduce("", (a, b) -> a.isEmpty() ? b : a + "\n" + b);
    }

    // ── Country-limited feed ───────────────────────────────────────────

    private void listingAt(String title, String country, Double lat, Double lng, String status) {
        Property p = listing(owner, title, status, true, false);
        p.setCountry(country);
        p.setLatitude(lat);
        p.setLongitude(lng);
    }

    @Test
    @DisplayName("country feed holds only that country's published listings, newest first")
    void countryFeedExcludesOtherCountriesAndDrafts() {
        listingAt("ke-old", "KE", null, null, "PUBLISHED");
        listingAt("tz", "TZ", null, null, "PUBLISHED");
        listingAt("ke-draft", "KE", null, null, "DRAFT");
        listingAt("unset", null, null, null, "PUBLISHED");
        flushAndClear();

        assertEquals(List.of("unset", "ke-old"),
                titles(propertyRepository.findPublishedInCountryPaged("KE", PageRequest.of(0, 20))));
    }

    @Test
    @DisplayName("located country feed is nearest first, keeps far listings and puts unpinned ones last")
    void countryFeedSortsByDistanceWithinTheCountry() {
        listingAt("unpinned", "KE", null, null, "PUBLISHED");
        listingAt("mombasa", "KE", -4.04, 39.67, "PUBLISHED");
        listingAt("nairobi", "KE", -1.29, 36.82, "PUBLISHED");
        listingAt("arusha", "TZ", -3.37, 36.68, "PUBLISHED");
        flushAndClear();

        assertEquals(List.of("nairobi", "mombasa", "unpinned"),
                titles(propertyRepository.findPublishedInCountryPagedSortedByDistance(
                        "KE", -1.28, 36.81, PageRequest.of(0, 20))));
    }
}
