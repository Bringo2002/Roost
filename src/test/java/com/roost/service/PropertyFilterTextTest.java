package com.roost.service;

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

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PropertyFilterTextTest {

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private ReviewRepository reviewRepository;

    @InjectMocks
    private PropertyService propertyService;

    @Test
    @DisplayName("text with no position is ordered by relevance, not newest-first")
    void textWithoutAPositionUsesRelevanceOrder() {
        when(propertyRepository.filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());
        when(propertyRepository.filterPropertiesFuzzy(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());

        propertyService.filter(null, null, null, null, null, null, null, null, null, null,
                "Kilimani", null, null, PageRequest.of(0, 20));

        verify(propertyRepository).filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class));
        verify(propertyRepository).filterPropertiesFuzzy(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class));
    }

    @Test
    @DisplayName("a first page that already matched does not run the typo query")
    void aHitSkipsTheTypoQuery() {
        when(propertyRepository.filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of(new com.roost.model.Property()));
        when(reviewRepository.findRatingSummariesByPropertyIds(any())).thenReturn(List.of());

        propertyService.filter(null, null, null, null, null, null, null, null, null, null,
                "Kilimani", null, null, PageRequest.of(0, 20));

        verify(propertyRepository, never()).filterPropertiesFuzzy(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(),
                any());
    }
}
