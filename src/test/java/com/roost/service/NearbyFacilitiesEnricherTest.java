package com.roost.service;

import com.roost.repository.PropertyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class NearbyFacilitiesEnricherTest {

    @Mock
    private FacilitySource facilitySource;
    @Mock
    private PropertyRepository propertyRepository;
    @Mock
    private MajorRoadFinder majorRoadFinder;

    private NearbyFacilitiesEnricher enricher;

    private NearbyFacilitiesEnricher newEnricher() {
        return new NearbyFacilitiesEnricher(facilitySource, propertyRepository, majorRoadFinder);
    }

    @Test
    void storesFacilitiesAsJsonAndReturnsTrueOnSuccess() {
        var facility = new Facility("TRM Mall", "mall", 600.0, -1.29, 36.82);
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(facility)));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        boolean result = enricher.enrich(42L, -1.28, 36.81);

        assertTrue(result);
        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(propertyRepository).updateNearbyFacilities(eq(42L), jsonCaptor.capture());
        assertTrue(jsonCaptor.getValue().contains("TRM Mall"));
        assertTrue(jsonCaptor.getValue().contains("\"category\":\"mall\""));
    }

    @Test
    void storesAnEmptyJsonArrayWhenGenuinelyNothingNearby() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of()));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));
        verify(propertyRepository).updateNearbyFacilities(42L, "[]");
    }

    @Test
    void doesNotWriteAnythingWhenLookupFails() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.empty());
        enricher = newEnricher();

        boolean result = enricher.enrich(42L, -1.28, 36.81);

        assertFalse(result);
        verify(propertyRepository, never()).updateNearbyFacilities(anyLong(), anyString());
    }

    @Test
    void returnsFalseIfTheRowWasGoneByTheTimeItWroteBack() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of()));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(0); // no row matched
        enricher = newEnricher();

        assertFalse(enricher.enrich(42L, -1.28, 36.81));
    }

    // ── the nearest major road ─────────────────────────────────────────────

    private static Facility mall(double distance) {
        return new Facility("TRM Mall", "mall", distance, -1.29, 36.82);
    }

    private static MajorRoadFinder.NearestRoad thikaRoad(double distance) {
        return new MajorRoadFinder.NearestRoad("Thika Road (A2)", "trunk", distance, -1.27, 36.82);
    }

    private String storedJson() {
        ArgumentCaptor<String> json = ArgumentCaptor.forClass(String.class);
        verify(propertyRepository).updateNearbyFacilities(eq(42L), json.capture());
        return json.getValue();
    }

    @Test
    void addsTheNearestRoadAndKeepsTheListNearestFirst() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(mall(600.0))));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest("KE", -1.28, 36.81, 5_000)).thenReturn(Optional.of(thikaRoad(1084.0)));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        String stored = storedJson();
        assertTrue(stored.contains("\"category\":\"road\""));
        assertTrue(stored.contains("Thika Road (A2)"));
        assertTrue(stored.indexOf("TRM Mall") < stored.indexOf("Thika Road (A2)"), "the mall is nearer");
    }

    @Test
    void aNearerRoadComesFirst() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(mall(600.0))));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest("KE", -1.28, 36.81, 5_000)).thenReturn(Optional.of(thikaRoad(300.0)));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        String stored = storedJson();
        assertTrue(stored.indexOf("Thika Road (A2)") < stored.indexOf("TRM Mall"), "the road is nearer");
    }

    @Test
    void aRoadAloneIsStoredWhenThereAreNoPlaces() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of()));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest("KE", -1.28, 36.81, 5_000)).thenReturn(Optional.of(thikaRoad(1084.0)));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        assertTrue(storedJson().contains("Thika Road (A2)"));
    }

    @Test
    void storesNoRoadWhenNoneIsNear() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(mall(600.0))));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest("KE", -1.28, 36.81, 5_000)).thenReturn(Optional.empty());
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        assertFalse(storedJson().contains("road"));
    }

    @Test
    void looksForTheRoadWithinFiveKilometres() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of()));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest("KE", -1.28, 36.81, NearbyFacilitiesEnricher.ROAD_RADIUS_METERS))
                .thenReturn(Optional.empty());
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        enricher.enrich(42L, -1.28, 36.81);

        assertEquals(5_000, NearbyFacilitiesEnricher.ROAD_RADIUS_METERS);
        verify(majorRoadFinder).nearest("KE", -1.28, 36.81, 5_000);
    }

    @Test
    void leavesTheListingUnsetWhenTheRoadsCannotBeRead() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(mall(600.0))));
        when(propertyRepository.findCountryById(42L)).thenReturn(Optional.of("KE"));
        when(majorRoadFinder.nearest(anyString(), anyDouble(), anyDouble(), anyInt()))
                .thenThrow(new IllegalStateException("database unavailable"));
        enricher = newEnricher();

        assertFalse(enricher.enrich(42L, -1.28, 36.81));
        verify(propertyRepository, never()).updateNearbyFacilities(anyLong(), anyString());
    }

    @Test
    void doesNotLookForARoadWhenTheListingHasNoCountry() {
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(mall(600.0))));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        verifyNoInteractions(majorRoadFinder);
        assertFalse(storedJson().contains("road"));
    }

    @Test
    void keepsARoadTheSourceAlreadyFound() {
        var road = new Facility("Old Road", "road", 900.0, -1.27, 36.82);
        when(facilitySource.lookup(-1.28, 36.81)).thenReturn(Optional.of(List.of(road)));
        when(propertyRepository.updateNearbyFacilities(eq(42L), anyString())).thenReturn(1);
        enricher = newEnricher();

        assertTrue(enricher.enrich(42L, -1.28, 36.81));

        verifyNoInteractions(majorRoadFinder);
        assertTrue(storedJson().contains("Old Road"));
    }
}
