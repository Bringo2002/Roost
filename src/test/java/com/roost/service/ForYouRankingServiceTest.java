package com.roost.service;

import com.roost.repository.ListingEventRepository;
import com.roost.repository.PropertyRepository;
import com.roost.repository.PropertyRepository.GeoPoint;
import com.roost.service.InterestAnchorService.Anchor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ForYouRankingServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Long USER = 7L;

    // Real places in Nairobi. Muthaiga is the user's area of interest. Reach at the default settings is
    // 9 km (3 x the 3 km cluster radius): a spot ~0.9 km from Muthaiga and Kilimani (~6.7 km) are inside it,
    // Karen (~15.8 km) and Kikuyu (~18.9 km) are not. The user stands in Kileleshwa: Kilimani is ~1.2 km
    // away, Karen ~9.5 km, Kikuyu ~13.8 km.
    private static final double[] MUTHAIGA = {-1.2540, 36.8330};
    private static final double[] NEAR_MUTHAIGA = {-1.2600, 36.8380};
    private static final double[] KILIMANI = {-1.2900, 36.7850};
    private static final double[] KAREN = {-1.3190, 36.7070};
    private static final double[] KIKUYU = {-1.2460, 36.6630};
    private static final double[] KILELESHWA = {-1.2790, 36.7830};

    private record Pt(Long getId, Double getLatitude, Double getLongitude) implements GeoPoint {}

    @Mock
    private InterestAnchorService anchorService;
    @Mock
    private ListingEventRepository listingEventRepository;
    @Mock
    private PropertyRepository propertyRepository;

    private ForYouRankingService service;

    @BeforeEach
    void setUp() {
        service = new ForYouRankingService(
                anchorService, listingEventRepository, propertyRepository, ForYouSettings.defaults());
    }

    private static Pt listing(long id, double[] place) {
        return new Pt(id, place[0], place[1]);
    }

    private void anchors(Anchor... anchors) {
        when(anchorService.anchorsFor(USER, NOW)).thenReturn(List.of(anchors));
    }

    private static Anchor anchor(double[] place, double weight) {
        return new Anchor(place[0], place[1], weight);
    }

    private void candidates(Pt... points) {
        when(propertyRepository.findPublishedGeoPoints(any(Pageable.class))).thenReturn(List.of(points));
    }

    private void seen(Long... ids) {
        when(listingEventRepository.findImpressedPropertyIds(eq(USER), any())).thenReturn(List.of(ids));
    }

    @Test
    @DisplayName("a user with no interest areas gets an empty ordering, so the caller falls back to the plain feed")
    void noAnchorsMeansNoOrdering() {
        when(anchorService.anchorsFor(USER, NOW)).thenReturn(List.of());

        assertTrue(service.rankedIds(USER, null, null, NOW).isEmpty());
        verifyNoInteractions(propertyRepository, listingEventRepository);
    }

    @Test
    @DisplayName("listings in the area of interest come first, closest to the anchor first, wherever the user stands")
    void interestingListingsLeadNearestAnchorFirst() {
        anchors(anchor(MUTHAIGA, 5));
        seen();
        candidates(listing(1, KILIMANI), listing(2, NEAR_MUTHAIGA), listing(3, MUTHAIGA));

        // The user is in Kileleshwa, yet the Muthaiga listings lead.
        assertEquals(List.of(3L, 2L, 1L), service.rankedIds(USER, KILELESHWA[0], KILELESHWA[1], NOW));
    }

    @Test
    @DisplayName("a listing near a heavier anchor outranks one at the same distance from a lighter anchor")
    void heavierAnchorWins() {
        anchors(anchor(MUTHAIGA, 3), anchor(KILIMANI, 9));
        seen();
        candidates(listing(1, MUTHAIGA), listing(2, KILIMANI));

        assertEquals(List.of(2L, 1L), service.rankedIds(USER, null, null, NOW));
    }

    @Test
    @DisplayName("a listing already shown to the user drops below a similar one they have not seen")
    void seenListingsAreDemoted() {
        anchors(anchor(MUTHAIGA, 5));
        seen(3L);
        candidates(listing(3, MUTHAIGA), listing(2, NEAR_MUTHAIGA));

        // 3 is closer to the anchor but was already shown; 2 is about a kilometre further, so it wins.
        assertEquals(List.of(2L, 3L), service.rankedIds(USER, null, null, NOW));
    }

    @Test
    @DisplayName("seen listings stay in the feed rather than disappearing")
    void seenListingsAreKept() {
        anchors(anchor(MUTHAIGA, 5));
        seen(3L);
        candidates(listing(3, MUTHAIGA));

        assertEquals(List.of(3L), service.rankedIds(USER, null, null, NOW));
    }

    @Test
    @DisplayName("listings out of reach follow, nearest to the user first when their position is known")
    void restSortedByDistanceToUser() {
        anchors(anchor(MUTHAIGA, 5));
        seen();
        candidates(listing(1, KIKUYU), listing(2, KAREN), listing(3, MUTHAIGA));

        // Kikuyu was listed first, but Karen is nearer to the user.
        assertEquals(List.of(3L, 2L, 1L), service.rankedIds(USER, KILELESHWA[0], KILELESHWA[1], NOW));
    }

    @Test
    @DisplayName("without the user's position the rest keep newest-first order")
    void restKeepsNewestFirstWithoutPosition() {
        anchors(anchor(MUTHAIGA, 5));
        seen();
        candidates(listing(9, KIKUYU), listing(8, KAREN));

        assertEquals(List.of(9L, 8L), service.rankedIds(USER, null, null, NOW));
    }

    @Test
    @DisplayName("a listing with no coordinates is kept, after the located ones")
    void unlocatedListingsComeLast() {
        anchors(anchor(MUTHAIGA, 5));
        seen();
        candidates(new Pt(1L, null, null), listing(2, KAREN));

        assertEquals(List.of(2L, 1L), service.rankedIds(USER, KILELESHWA[0], KILELESHWA[1], NOW));
    }

    @Test
    @DisplayName("every candidate appears exactly once")
    void everyCandidateAppearsOnce() {
        anchors(anchor(MUTHAIGA, 5));
        seen(2L);
        candidates(listing(1, KAREN), listing(2, MUTHAIGA), listing(3, NEAR_MUTHAIGA), new Pt(4L, null, null));

        List<Long> ids = service.rankedIds(USER, KILELESHWA[0], KILELESHWA[1], NOW);

        assertEquals(4, ids.size());
        assertEquals(Set.of(1L, 2L, 3L, 4L), Set.copyOf(ids));
    }
}
