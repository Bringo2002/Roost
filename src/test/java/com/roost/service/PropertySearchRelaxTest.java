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

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Relaxed search: when every word is required and nothing matches, the
 *  service drops one word at a time (last typed first) on the first page. */
@ExtendWith(MockitoExtension.class)
class PropertySearchRelaxTest {

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private ReviewRepository reviewRepository;

    @InjectMocks
    private PropertyService propertyService;

    private void exactFindsNothing(String t1, String t2) {
        when(propertyRepository.filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(t1), eq(t2), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());
    }

    private List<Property> fuzzy(String t1, String t2) {
        return propertyRepository.filterPropertiesFuzzy(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq(t1), t2 == null ? isNull() : eq(t2), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class));
    }

    @Test
    @DisplayName("an unknown last word is dropped and the rest still finds the listing")
    void dropsTheLastWordFirst() {
        Property hit = new Property();
        exactFindsNothing("kilimani", "gorgeous");
        // Both words are 6+ characters, so the typo query runs first and misses.
        when(fuzzy("kilimani", "gorgeous")).thenReturn(List.of());
        when(fuzzy("kilimani", null)).thenReturn(List.of(hit));
        when(reviewRepository.findRatingSummariesByPropertyIds(any())).thenReturn(List.of());

        List<Property> out = propertyService.filter(null, null, null, null, null, null, null, null, null, null,
                "kilimani gorgeous", null, null, PageRequest.of(0, 20));

        assertThat(out).containsExactly(hit);
    }

    @Test
    @DisplayName("a single-word query is never relaxed")
    void singleWordIsNotRelaxed() {
        when(propertyRepository.filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), isNull(), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());
        when(fuzzy("kilimani", null)).thenReturn(List.of());

        List<Property> out = propertyService.filter(null, null, null, null, null, null, null, null, null, null,
                "kilimani", null, null, PageRequest.of(0, 20));

        assertThat(out).isEmpty();
        verify(propertyRepository).filterPropertiesFuzzy(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(),
                any());
    }

    @Test
    @DisplayName("later pages are never relaxed")
    void laterPagesAreExact() {
        when(propertyRepository.filterPropertiesByRelevance(
                isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(), isNull(),
                eq("kilimani"), eq("gorgeous"), isNull(), isNull(), isNull(), isNull(),
                isNull(), isNull(), isNull(), isNull(),
                any(Pageable.class)))
                .thenReturn(List.of());

        List<Property> out = propertyService.filter(null, null, null, null, null, null, null, null, null, null,
                "kilimani gorgeous", null, null, PageRequest.of(1, 20));

        assertThat(out).isEmpty();
        verify(propertyRepository, never()).filterPropertiesFuzzy(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(),
                any());
    }
}
