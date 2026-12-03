package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.PropertyRepository;
import com.roost.repository.ReviewRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** {@link PropertyService#getForYouProperties}: paging through the ranked ids, and the fallbacks. */
@ExtendWith(MockitoExtension.class)
class PropertyForYouTest {

    @Mock
    private PropertyRepository propertyRepository;
    @Mock
    private ReviewRepository reviewRepository;
    @Mock
    private ForYouRankingService forYouRankingService;

    @InjectMocks
    private PropertyService propertyService;

    private static Property property(long id) {
        Property p = new Property();
        p.setId(id);
        return p;
    }

    private void ranking(Long... ids) {
        when(forYouRankingService.rankedIds(eq(7L), any(), any(), any(Instant.class))).thenReturn(List.of(ids));
    }

    @Test
    @DisplayName("returns the requested page of the ranking in ranked order, whatever order the database returns")
    void returnsRequestedPageInRankedOrder() {
        ranking(5L, 3L, 9L, 1L, 8L);
        // Page 1 of size 2 is ranks 3 and 4: ids 9 and 1.
        when(propertyRepository.findByIdIn(List.of(9L, 1L))).thenReturn(List.of(property(1), property(9)));

        List<Property> result = propertyService.getForYouProperties(7L, null, null, PageRequest.of(1, 2));

        assertEquals(List.of(9L, 1L), result.stream().map(Property::getId).toList());
    }

    @Test
    @DisplayName("the last page holds what is left of the ranking")
    void lastPageIsShort() {
        ranking(5L, 3L, 9L);
        when(propertyRepository.findByIdIn(List.of(9L))).thenReturn(List.of(property(9)));

        List<Property> result = propertyService.getForYouProperties(7L, null, null, PageRequest.of(1, 2));

        assertEquals(List.of(9L), result.stream().map(Property::getId).toList());
    }

    @Test
    @DisplayName("a page past the end is empty and loads nothing")
    void pastTheEndIsEmpty() {
        ranking(5L, 3L);

        List<Property> result = propertyService.getForYouProperties(7L, null, null, PageRequest.of(1, 2));

        assertEquals(List.of(), result);
        verify(propertyRepository, never()).findByIdIn(anyCollection());
    }

    @Test
    @DisplayName("a listing no longer published when its page loads is left out")
    void unpublishedListingIsDropped() {
        ranking(5L, 3L);
        Property draft = property(3);
        draft.setStatus("DRAFT");
        when(propertyRepository.findByIdIn(List.of(5L, 3L))).thenReturn(List.of(property(5), draft));

        List<Property> result = propertyService.getForYouProperties(7L, null, null, PageRequest.of(0, 2));

        assertEquals(List.of(5L), result.stream().map(Property::getId).toList());
    }

    @Test
    @DisplayName("a user with no interest areas gets the plain feed")
    void noRankingFallsBackToPlainFeed() {
        ranking();
        Pageable page = PageRequest.of(0, 10);
        when(propertyRepository.findByStatusPublishedPaged(page)).thenReturn(List.of(property(2)));

        List<Property> result = propertyService.getForYouProperties(7L, null, null, page);

        assertEquals(List.of(2L), result.stream().map(Property::getId).toList());
        verify(propertyRepository, never()).findByIdIn(anyCollection());
    }

    @Test
    @DisplayName("the plain feed is nearest-first when the user's position is known")
    void fallbackKeepsNearestFirst() {
        ranking();
        Pageable page = PageRequest.of(0, 10);
        when(propertyRepository.findByStatusPublishedPagedSortedByDistance(-1.28, 36.82, page))
                .thenReturn(List.of(property(2)));

        List<Property> result = propertyService.getForYouProperties(7L, -1.28, 36.82, page);

        assertEquals(List.of(2L), result.stream().map(Property::getId).toList());
    }

    @Test
    @DisplayName("someone not signed in gets the plain feed without any ranking")
    void anonymousGetsPlainFeed() {
        Pageable page = PageRequest.of(0, 10);
        when(propertyRepository.findByStatusPublishedPaged(page)).thenReturn(List.of(property(2)));

        List<Property> result = propertyService.getForYouProperties(null, null, null, page);

        assertEquals(List.of(2L), result.stream().map(Property::getId).toList());
        verifyNoInteractions(forYouRankingService);
    }
}
