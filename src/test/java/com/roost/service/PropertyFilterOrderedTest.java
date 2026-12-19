package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.PropertyRepository;
import com.roost.repository.ReviewRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PropertyFilterOrderedTest {

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private ReviewRepository reviewRepository;

    @InjectMocks
    private PropertyService propertyService;

    private final Pageable page = PageRequest.of(1, 10);

    @Test
    @DisplayName("a price order puts its Sort on the page it was asked for, with filters and tokens passed through")
    void passesTheSortAndTheRequestedPage() {
        when(propertyRepository.filterProperties(
                eq("RENTAL"), eq(10000.0), isNull(), eq(2), isNull(), eq(true), isNull(), isNull(), isNull(), eq(true),
                eq("sunny"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());

        propertyService.filterOrdered("RENTAL", 10000.0, null, 2, null, true, null, null, null, true,
                "sunny", null, null, PropertySort.PRICE_ASC, page);

        ArgumentCaptor<Pageable> sent = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyRepository).filterProperties(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), sent.capture());
        assertEquals(1, sent.getValue().getPageNumber());
        assertEquals(10, sent.getValue().getPageSize());
        assertEquals(PropertySort.PRICE_ASC.order(), sent.getValue().getSort());
    }

    @Test
    @DisplayName("a known position bounds the area but never sorts: the order is still the requested one")
    void positionBoundsButDoesNotSort() {
        when(propertyRepository.filterProperties(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(),
                any(Pageable.class)))
                .thenReturn(List.of());

        propertyService.filterOrdered(null, null, null, null, null, null, null, null, null, null,
                null, -1.2921, 36.8219, PropertySort.NEWEST, page);

        ArgumentCaptor<Double> minLat = ArgumentCaptor.forClass(Double.class);
        ArgumentCaptor<Double> maxLat = ArgumentCaptor.forClass(Double.class);
        ArgumentCaptor<Pageable> sent = ArgumentCaptor.forClass(Pageable.class);
        verify(propertyRepository).filterProperties(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                minLat.capture(), maxLat.capture(), any(), any(), sent.capture());
        assertTrue(minLat.getValue() < -1.2921 && -1.2921 < maxLat.getValue());
        assertEquals(Sort.by(Sort.Direction.DESC, "id"), sent.getValue().getSort());
    }

    @Test
    @DisplayName("half a position is no position: nothing is bounded")
    void halfAPositionIsNoBound() {
        when(propertyRepository.filterProperties(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());

        propertyService.filterOrdered(null, null, null, null, null, null, null, null, null, null,
                null, null, 36.8219, PropertySort.PRICE_DESC, page);

        verify(propertyRepository).filterProperties(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class));
    }

    @Test
    @DisplayName("RECOMMENDED is refused here, because it is ranked by its own query")
    void recommendedIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> propertyService.filterOrdered(
                null, null, null, null, null, null, null, null, null, null,
                null, null, null, PropertySort.RECOMMENDED, page));
        verifyNoInteractions(propertyRepository);
    }
}
