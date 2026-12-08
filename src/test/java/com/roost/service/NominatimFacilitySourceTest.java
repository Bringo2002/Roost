package com.roost.service;

import com.roost.service.NearbyFacilitiesService.Facility;
import com.roost.service.PlaceFinder.FoundPlace;
import com.roost.service.PlaceFinder.PlaceKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for {@link NominatimFacilitySource} with a fake {@link PlaceFinder}.
 * The places and coordinates are real ones Nominatim returned around Muthaiga
 * (Nairobi); the distances were worked out from them with the haversine
 * formula.
 */
class NominatimFacilitySourceTest {

    private static final double LAT = -1.2540;
    private static final double LNG = 36.8350;

    private static final FoundPlace AGA_KHAN = new FoundPlace("Aga Khan University Hospital", -1.2617938, 36.8238411); // 1513 m
    private static final FoundPlace GERTRUDES = new FoundPlace("Gertrude's Children Hospital", -1.2556285, 36.8316329); // 416 m
    private static final FoundPlace PEDIATRICS = new FoundPlace("Muthaiga Pediatrics", -1.2554706, 36.8317204); // 400 m
    private static final FoundPlace ANKA = new FoundPlace("Anka Hospital", -1.2775578, 36.8481309); // 2999 m
    private static final FoundPlace IFTIN = new FoundPlace("Iftin Shopping Mall", -1.2758276, 36.8488946); // 2877 m
    private static final FoundPlace DARUL_SALAM = new FoundPlace("Darul Salam Shopping Centre", -1.2755994, 36.8488469); // 2853 m
    private static final FoundPlace KEEKOROK = new FoundPlace("Keekorok Shopping Mall", -1.2808735, 36.8240287); // 3228 m

    // Illustrative places: the names are generic and the coordinates are made up, placed at known
    // distances from the origin so the tests can check the maths.
    private static final FoundPlace SUPERMARKET_NEAR = new FoundPlace("Sample Supermarket", -1.2585, 36.8350); // 500 m
    private static final FoundPlace SUPERMARKET_FAR = new FoundPlace("Far Supermarket", -1.2630, 36.8350); // 1001 m
    private static final FoundPlace PHARMACY = new FoundPlace("Sample Chemist", -1.2540, 36.8400); // 556 m
    private static final FoundPlace SCHOOL = new FoundPlace("Sample Primary School", -1.2711, 36.8350); // 1901 m
    private static final FoundPlace TWO_AND_A_HALF_KM = new FoundPlace("Distant Place", -1.2764832, 36.8350); // 2500 m

    /** Hospitals and malls as given; supermarkets, pharmacies and schools as given; nothing else. */
    private static NominatimFacilitySource source(List<FoundPlace> hospitals, List<FoundPlace> malls,
                                                  List<FoundPlace> supermarkets, List<FoundPlace> pharmacies,
                                                  List<FoundPlace> schools) {
        return new NominatimFacilitySource((kind, lat, lng, radius) -> switch (kind) {
            case HOSPITAL -> hospitals;
            case MALL -> malls;
            case SUPERMARKET -> supermarkets;
            case PHARMACY -> pharmacies;
            case SCHOOL -> schools;
        });
    }

    private static NominatimFacilitySource source(List<FoundPlace> hospitals, List<FoundPlace> malls) {
        return source(hospitals, malls, List.of(), List.of(), List.of());
    }

    @Test
    @DisplayName("returns the nearest hospital and the nearest mall, nearest first")
    void returnsTheNearestOfEachKind() {
        var result = source(List.of(AGA_KHAN, GERTRUDES, PEDIATRICS), List.of(IFTIN, DARUL_SALAM))
                .lookup(LAT, LNG);

        List<Facility> facilities = result.orElseThrow();
        assertEquals(2, facilities.size());

        assertEquals("Muthaiga Pediatrics", facilities.get(0).name());
        assertEquals("hospital", facilities.get(0).category());
        assertEquals(399.6, facilities.get(0).distanceMeters(), 1.0);

        assertEquals("Darul Salam Shopping Centre", facilities.get(1).name());
        assertEquals("mall", facilities.get(1).category());
        assertEquals(2852.7, facilities.get(1).distanceMeters(), 1.0);
    }

    @Test
    @DisplayName("also returns the nearest supermarket, pharmacy and school, all nearest first")
    void returnsEveryKindNearestFirst() {
        var result = source(List.of(PEDIATRICS), List.of(DARUL_SALAM),
                List.of(SUPERMARKET_FAR, SUPERMARKET_NEAR), List.of(PHARMACY), List.of(SCHOOL))
                .lookup(LAT, LNG);

        List<Facility> facilities = result.orElseThrow();
        assertEquals(List.of("hospital", "supermarket", "pharmacy", "school", "mall"),
                facilities.stream().map(Facility::category).toList());
        assertEquals("Sample Supermarket", facilities.get(1).name());
        assertEquals(500.4, facilities.get(1).distanceMeters(), 1.0);
        assertEquals(555.8, facilities.get(2).distanceMeters(), 1.0);
        assertEquals(1901.4, facilities.get(3).distanceMeters(), 1.0);
    }

    @Test
    @DisplayName("an everyday place has a shorter reach (2 km) than a mall or hospital (3 km)")
    void everydayPlacesHaveAShorterReach() {
        var result = source(List.of(TWO_AND_A_HALF_KM), List.of(TWO_AND_A_HALF_KM),
                List.of(TWO_AND_A_HALF_KM), List.of(TWO_AND_A_HALF_KM), List.of(TWO_AND_A_HALF_KM))
                .lookup(LAT, LNG);

        assertEquals(List.of("hospital", "mall"),
                result.orElseThrow().stream().map(Facility::category).sorted().toList());
    }

    @Test
    @DisplayName("a place beyond the search radius is left out")
    void dropsPlacesBeyondTheRadius() {
        var result = source(List.of(GERTRUDES), List.of(KEEKOROK)).lookup(LAT, LNG);

        List<Facility> facilities = result.orElseThrow();
        assertEquals(1, facilities.size());
        assertEquals("hospital", facilities.get(0).category());
    }

    @Test
    @DisplayName("a place just inside the radius is kept")
    void keepsAPlaceJustInsideTheRadius() {
        var result = source(List.of(ANKA), List.of()).lookup(LAT, LNG);

        List<Facility> facilities = result.orElseThrow();
        assertEquals(1, facilities.size());
        assertEquals("Anka Hospital", facilities.get(0).name());
    }

    @Test
    @DisplayName("nothing nearby is an empty list, which is a real answer")
    void nothingNearbyIsAnEmptyList() {
        Optional<List<Facility>> result = source(List.of(), List.of()).lookup(LAT, LNG);

        assertEquals(Optional.of(List.of()), result);
    }

    @Test
    @DisplayName("a failed hospital search gives no answer at all")
    void failedHospitalSearchGivesNoAnswer() {
        var source = new NominatimFacilitySource((kind, lat, lng, radius) -> {
            if (kind == PlaceKind.HOSPITAL) {
                throw new GeocodingUnavailableException("Nominatim answered HTTP 502");
            }
            return List.of(DARUL_SALAM);
        });

        assertEquals(Optional.empty(), source.lookup(LAT, LNG));
    }

    @Test
    @DisplayName("a failed mall search gives no answer at all, so a half-answer is never stored")
    void failedMallSearchGivesNoAnswer() {
        var source = new NominatimFacilitySource((kind, lat, lng, radius) -> {
            if (kind == PlaceKind.MALL) {
                throw new GeocodingUnavailableException("Nominatim answered HTTP 502");
            }
            return List.of(GERTRUDES);
        });

        assertEquals(Optional.empty(), source.lookup(LAT, LNG));
    }

    @Test
    @DisplayName("a failed supermarket search gives no answer at all")
    void failedSupermarketSearchGivesNoAnswer() {
        var source = new NominatimFacilitySource((kind, lat, lng, radius) -> {
            if (kind == PlaceKind.SUPERMARKET) {
                throw new GeocodingUnavailableException("Nominatim answered HTTP 502");
            }
            return List.of(GERTRUDES);
        });

        assertEquals(Optional.empty(), source.lookup(LAT, LNG));
    }

    @Test
    @DisplayName("searches every kind around the listing, with each kind's own reach")
    void searchesEveryKindAroundTheListing() {
        List<String> calls = new ArrayList<>();
        var source = new NominatimFacilitySource((kind, lat, lng, radius) -> {
            calls.add(kind + "@" + lat + "," + lng + "/" + radius);
            return List.of();
        });

        source.lookup(LAT, LNG);

        String at = "@" + LAT + "," + LNG + "/";
        assertEquals(List.of("MALL" + at + "3000", "HOSPITAL" + at + "3000", "SUPERMARKET" + at + "2000",
                "PHARMACY" + at + "2000", "SCHOOL" + at + "2000"), calls);
        assertTrue(NominatimFacilitySource.FAR_RADIUS_METERS == 3_000);
        assertTrue(NominatimFacilitySource.NEAR_RADIUS_METERS == 2_000);
    }
}
