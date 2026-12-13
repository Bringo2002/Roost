package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.PropertyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ComparableListingFinderTest {

    private static final Instant NOW = Instant.parse("2026-12-01T12:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final LocalDateTime NOW_LOCAL = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

    // Kilimani, Nairobi. One degree of latitude is about 111 km, so these offsets are easy to reason about.
    private static final double LAT = -1.2900;
    private static final double LNG = 36.7850;
    private static final double RADIUS_KM = 2.0;

    @Mock
    private PropertyRepository propertyRepository;

    private ComparableListingFinder finder;

    @BeforeEach
    void setUp() {
        // Default clock shape: comparables must have been confirmed within the last 365 days.
        finder = new ComparableListingFinder(propertyRepository, 365, CLOCK);
    }

    private static Property subject() {
        Property p = listing(1L, LAT, LNG);
        p.setLocation("Kilimani");
        return p;
    }

    private static Property listing(long id, Double lat, Double lng) {
        Property p = new Property();
        p.setId(id);
        p.setHouseType("2BR");
        p.setBedrooms(2);
        p.setPrice(50_000);
        p.setLatitude(lat);
        p.setLongitude(lng);
        return p;
    }

    /** A listing roughly [km] due north of the subject. */
    private static Property northOf(long id, double km) {
        return listing(id, LAT + km / 111.19, LNG);
    }

    private void boxReturns(List<Property> rows) {
        when(propertyRepository.findComparablesInBox(
                anyString(), anyInt(), anyString(), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                any(LocalDateTime.class), anyLong(), any(Pageable.class)))
                .thenReturn(rows);
    }

    @Test
    @DisplayName("keeps only listings inside the radius and returns the nearest first")
    void nearestFirstWithinRadius() {
        Property far = northOf(10, 1.8);
        Property near = northOf(11, 0.3);
        Property mid = northOf(12, 1.0);
        // Inside the pre-filter box but outside the circle: a corner.
        Property corner = listing(13, LAT + 1.9 / 111.19, LNG + 1.9 / 111.19);
        boxReturns(List.of(far, corner, near, mid));

        List<Property> found = finder.find(subject(), RADIUS_KM, 100);

        assertEquals(List.of(near, mid, far), found);
    }

    @Test
    @DisplayName("honours the limit after sorting, so the nearest are the ones kept")
    void limitKeepsTheNearest() {
        Property a = northOf(10, 0.2);
        Property b = northOf(11, 0.4);
        Property c = northOf(12, 0.6);
        Property d = northOf(13, 0.8);
        boxReturns(List.of(d, b, c, a));

        assertEquals(List.of(a, b, c), finder.find(subject(), RADIUS_KM, 3));
    }

    @Test
    @DisplayName("two listings pinned on exactly the same spot are comparable and do not fail")
    void identicalCoordinates() {
        Property sameSpot = listing(10, LAT, LNG);
        Property sameSpot2 = listing(11, LAT, LNG);
        Property sameSpot3 = listing(12, LAT, LNG);
        boxReturns(List.of(sameSpot, sameSpot2, sameSpot3));

        assertEquals(3, finder.find(subject(), RADIUS_KM, 100).size());
    }

    @Test
    @DisplayName("falls back to the same location text when too few are nearby")
    void fallsBackToLocation() {
        boxReturns(List.of(northOf(10, 0.5), northOf(11, 1.0)));
        List<Property> byLocation = new ArrayList<>(List.of(northOf(20, 5), northOf(21, 6), northOf(22, 7)));
        when(propertyRepository.findComparablesByLocation(
                anyString(), anyInt(), anyString(), anyString(), any(LocalDateTime.class), anyLong(), any(Pageable.class)))
                .thenReturn(byLocation);

        assertSame(byLocation, finder.find(subject(), RADIUS_KM, 100));
    }

    @Test
    @DisplayName("a listing without coordinates goes straight to the location match")
    void noCoordinates() {
        Property s = subject();
        s.setLatitude(null);
        s.setLongitude(null);
        List<Property> byLocation = List.of(northOf(20, 5));
        when(propertyRepository.findComparablesByLocation(
                anyString(), anyInt(), anyString(), anyString(), any(LocalDateTime.class), anyLong(), any(Pageable.class)))
                .thenReturn(byLocation);

        assertSame(byLocation, finder.find(s, RADIUS_KM, 100));
        verify(propertyRepository, never()).findComparablesInBox(
                anyString(), anyInt(), anyString(), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                any(LocalDateTime.class), anyLong(), any(Pageable.class));
    }

    @Test
    @DisplayName("only compares within the subject's own country")
    void sameCountryOnly() {
        Property s = subject();
        s.setCountry("UG");
        boxReturns(List.of());

        finder.find(s, RADIUS_KM, 100);

        verify(propertyRepository).findComparablesInBox(
                eq("2BR"), eq(2), eq("UG"), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                any(LocalDateTime.class), eq(1L), any(Pageable.class));
    }

    @Test
    @DisplayName("a listing with no country is treated as the default market, as the entity does")
    void missingCountryDefaultsToKenya() {
        Property s = subject();
        s.setCountry(null);
        boxReturns(List.of());

        finder.find(s, RADIUS_KM, 100);

        verify(propertyRepository).findComparablesInBox(
                anyString(), anyInt(), eq("KE"), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                any(LocalDateTime.class), anyLong(), any(Pageable.class));
    }

    @Test
    @DisplayName("only listings confirmed within the age window are asked for")
    void recencyWindow() {
        boxReturns(List.of());
        ArgumentCaptor<LocalDateTime> since = ArgumentCaptor.forClass(LocalDateTime.class);

        finder.find(subject(), RADIUS_KM, 100);

        verify(propertyRepository).findComparablesInBox(
                anyString(), anyInt(), anyString(), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                since.capture(), anyLong(), any(Pageable.class));
        assertEquals(NOW_LOCAL.minusDays(365), since.getValue());
    }

    @Test
    @DisplayName("a brand-new listing with no id excludes nothing real")
    void unsavedSubjectUsesSentinelId() {
        Property s = subject();
        s.setId(null);
        boxReturns(List.of());

        finder.find(s, RADIUS_KM, 100);

        verify(propertyRepository).findComparablesInBox(
                anyString(), anyInt(), anyString(), anyDouble(), anyDouble(), anyDouble(), anyDouble(),
                any(LocalDateTime.class), eq(-1L), any(Pageable.class));
    }

    @Test
    @DisplayName("the pre-filter box is large enough to contain the whole search circle")
    void boxCoversTheCircle() {
        boxReturns(List.of());
        ArgumentCaptor<Double> minLat = ArgumentCaptor.forClass(Double.class);
        ArgumentCaptor<Double> maxLat = ArgumentCaptor.forClass(Double.class);
        ArgumentCaptor<Double> minLng = ArgumentCaptor.forClass(Double.class);
        ArgumentCaptor<Double> maxLng = ArgumentCaptor.forClass(Double.class);

        finder.find(subject(), RADIUS_KM, 100);

        verify(propertyRepository).findComparablesInBox(
                anyString(), anyInt(), anyString(), minLat.capture(), maxLat.capture(), minLng.capture(),
                maxLng.capture(), any(LocalDateTime.class), anyLong(), any(Pageable.class));
        // A point exactly the radius away north, south, east and west must be inside the box.
        assertTrue(minLat.getValue() <= LAT - RADIUS_KM / 111.2);
        assertTrue(maxLat.getValue() >= LAT + RADIUS_KM / 111.2);
        double lngKm = 111.32 * Math.cos(Math.toRadians(LAT));
        assertTrue(minLng.getValue() <= LNG - RADIUS_KM / lngKm);
        assertTrue(maxLng.getValue() >= LNG + RADIUS_KM / lngKm);
    }

    @Test
    @DisplayName("distance: zero for the same point, never NaN, and about 111 km per degree of latitude")
    void haversine() {
        assertEquals(0.0, ComparableListingFinder.distanceKm(LAT, LNG, LAT, LNG), 1e-9);
        assertFalse(Double.isNaN(ComparableListingFinder.distanceKm(0, 0, 0, 0)));
        assertEquals(111.19, ComparableListingFinder.distanceKm(0, 36.0, 1, 36.0), 0.05);
        // Kilimani to Karen, Nairobi, is roughly 9 km.
        assertEquals(9.0, ComparableListingFinder.distanceKm(-1.2900, 36.7850, -1.3190, 36.7070), 1.0);
    }
}
