package com.roost.service;

import com.roost.repository.ListingEventRepository;
import com.roost.repository.ListingEventRepository.EngagementPoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class InterestAnchorServiceTest {

    private static final Instant NOW = Instant.parse("2026-11-30T12:00:00Z");
    private static final Long USER = 7L;

    // Real places in Nairobi: Muthaiga and a spot about a kilometre from it, Kilimani (~7 km away), Karen (~16 km).
    private static final double[] MUTHAIGA = {-1.2540, 36.8330};
    private static final double[] NEAR_MUTHAIGA = {-1.2600, 36.8380};
    private static final double[] KILIMANI = {-1.2900, 36.7850};
    private static final double[] KAREN = {-1.3190, 36.7070};

    /** The repository's projection, as a record: its accessors are the getters the interface asks for. */
    private record Point(Double getLatitude, Double getLongitude, String getEventType, Instant getCreatedAt)
            implements EngagementPoint {}

    @Mock
    private ListingEventRepository listingEventRepository;

    private InterestAnchorService service;

    @BeforeEach
    void setUp() {
        service = new InterestAnchorService(listingEventRepository, ForYouSettings.defaults());
    }

    private static Point at(double[] place, String type, long daysAgo) {
        return new Point(place[0], place[1], type, NOW.minus(Duration.ofDays(daysAgo)));
    }

    private void history(Point... points) {
        when(listingEventRepository.findEngagementPoints(eq(USER), any(), any(), any()))
                .thenReturn(List.of(points));
    }

    @Test
    @DisplayName("a user with no history has no anchors")
    void noHistoryMeansNoAnchors() {
        history();

        assertTrue(service.anchorsFor(USER, NOW).isEmpty());
    }

    @Test
    @DisplayName("a recent save is enough evidence for an anchor, placed at the listing")
    void aSaveMakesAnAnchor() {
        history(at(MUTHAIGA, "SAVE", 0));

        List<InterestAnchorService.Anchor> anchors = service.anchorsFor(USER, NOW);

        assertEquals(1, anchors.size());
        assertEquals(MUTHAIGA[0], anchors.get(0).latitude(), 1e-9);
        assertEquals(MUTHAIGA[1], anchors.get(0).longitude(), 1e-9);
        assertEquals(3.0, anchors.get(0).weight(), 1e-9);
    }

    @Test
    @DisplayName("a single stray click is not enough evidence for an anchor")
    void aSingleClickIsNotEnough() {
        history(at(MUTHAIGA, "CLICK", 0));

        assertTrue(service.anchorsFor(USER, NOW).isEmpty());
    }

    @Test
    @DisplayName("opening one listing many times counts once, so it cannot become an anchor by repetition")
    void repeatedActionsOnOnePlaceCountOnce() {
        history(at(MUTHAIGA, "CLICK", 0), at(MUTHAIGA, "CLICK", 0), at(MUTHAIGA, "CLICK", 1),
                at(MUTHAIGA, "CLICK", 1), at(MUTHAIGA, "CLICK", 2));

        assertTrue(service.anchorsFor(USER, NOW).isEmpty());
    }

    @Test
    @DisplayName("a place is worth its strongest action, not the sum of its actions")
    void aPlaceIsWorthItsStrongestAction() {
        history(at(MUTHAIGA, "CLICK", 0), at(MUTHAIGA, "APPLICATION", 0));

        assertEquals(8.0, service.anchorsFor(USER, NOW).get(0).weight(), 1e-9);
    }

    @Test
    @DisplayName("old actions fade: a save a month ago is gone, an application two weeks ago still counts")
    void oldActionsFade() {
        history(at(MUTHAIGA, "SAVE", 30));
        assertTrue(service.anchorsFor(USER, NOW).isEmpty());

        history(at(MUTHAIGA, "APPLICATION", 14));
        List<InterestAnchorService.Anchor> anchors = service.anchorsFor(USER, NOW);

        assertEquals(1, anchors.size());
        assertEquals(8.0 * Math.exp(-1.0), anchors.get(0).weight(), 1e-6);
    }

    @Test
    @DisplayName("places within the cluster radius merge into one anchor centred between them")
    void nearbyPlacesMerge() {
        history(at(MUTHAIGA, "SAVE", 0), at(NEAR_MUTHAIGA, "SAVE", 0));

        List<InterestAnchorService.Anchor> anchors = service.anchorsFor(USER, NOW);

        assertEquals(1, anchors.size());
        assertEquals(6.0, anchors.get(0).weight(), 1e-9);
        assertEquals((MUTHAIGA[0] + NEAR_MUTHAIGA[0]) / 2, anchors.get(0).latitude(), 1e-9);
        assertEquals((MUTHAIGA[1] + NEAR_MUTHAIGA[1]) / 2, anchors.get(0).longitude(), 1e-9);
    }

    @Test
    @DisplayName("only the strongest areas are kept, strongest first")
    void onlyTheStrongestAreasAreKept() {
        history(at(MUTHAIGA, "SAVE", 0), at(KILIMANI, "CHAT_STARTED", 0), at(KAREN, "APPLICATION", 0));

        List<InterestAnchorService.Anchor> anchors = service.anchorsFor(USER, NOW);

        assertEquals(2, anchors.size());
        assertEquals(KAREN[0], anchors.get(0).latitude(), 1e-9);
        assertEquals(KILIMANI[0], anchors.get(1).latitude(), 1e-9);
    }

    @Test
    @DisplayName("event types that are not signals of interest are ignored")
    void unknownTypesAreIgnored() {
        history(at(MUTHAIGA, "IMPRESSION", 0), at(MUTHAIGA, "IMPRESSION", 0), at(MUTHAIGA, "IMPRESSION", 0));

        assertTrue(service.anchorsFor(USER, NOW).isEmpty());
    }

    @Test
    @DisplayName("reads the user's last 30 days, the four signal types only, capped at 200 events")
    void readsABoundedWindowOfSignalTypes() {
        history();

        service.anchorsFor(USER, NOW);

        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<String>> types = ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<Pageable> page = ArgumentCaptor.forClass(Pageable.class);
        verify(listingEventRepository).findEngagementPoints(eq(USER), since.capture(), types.capture(), page.capture());
        assertEquals(NOW.minus(Duration.ofDays(30)), since.getValue());
        assertEquals(List.of("CLICK", "SAVE", "CHAT_STARTED", "APPLICATION"), types.getValue());
        assertEquals(200, page.getValue().getPageSize());
    }
}
