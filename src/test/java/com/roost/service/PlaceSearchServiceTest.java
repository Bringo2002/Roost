package com.roost.service;

import com.roost.dto.PlaceSearchResult;
import com.roost.exception.ApiException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlaceSearchServiceTest {

    private static GeocodedPlace place(String name, double lat, double lng) {
        return new GeocodedPlace(name, lat, lng, lat - 0.1, lat + 0.1, lng - 0.1, lng + 0.1);
    }

    private static ApiException failure(Runnable call) {
        return assertThrows(ApiException.class, call::run);
    }

    @Test
    @DisplayName("returns the geocoder's places as results, best match first")
    void returnsPlacesInOrder() {
        PlaceSearchService service = new PlaceSearchService((q, country) -> List.of(
                place("London, England, United Kingdom", 51.5072, -0.1276),
                place("London, Ontario, Canada", 42.9849, -81.2453)));

        List<PlaceSearchResult> results = service.search("London", null);

        assertEquals(List.of(
                new PlaceSearchResult("London, England, United Kingdom", 51.5072, -0.1276),
                new PlaceSearchResult("London, Ontario, Canada", 42.9849, -81.2453)), results);
    }

    @Test
    @DisplayName("nothing found is an empty list, not an error")
    void nothingFoundIsEmpty() {
        assertTrue(new PlaceSearchService((q, country) -> List.of()).search("Nowhereville", null).isEmpty());
    }

    @Test
    @DisplayName("tidies the text and passes the country on in upper case, or null for anywhere")
    void tidiesTheQueryAndPassesTheCountry() {
        AtomicReference<String> seenQuery = new AtomicReference<>();
        AtomicReference<String> seenCountry = new AtomicReference<>("unset");
        PlaceSearchService service = new PlaceSearchService((q, country) -> {
            seenQuery.set(q);
            seenCountry.set(country);
            return List.of();
        });

        service.search("   Kilimani,   \t Nairobi  ", " ke ");
        assertEquals("Kilimani, Nairobi", seenQuery.get());
        assertEquals("KE", seenCountry.get());

        service.search("Dubai", "  ");
        assertNull(seenCountry.get());
        service.search("Dubai", null);
        assertNull(seenCountry.get());
    }

    @Test
    @DisplayName("a missing, blank, too short or too long query is a 400 and never reaches the geocoder")
    void badQueriesAreRejected() {
        AtomicInteger calls = new AtomicInteger();
        PlaceSearchService service = new PlaceSearchService((q, country) -> {
            calls.incrementAndGet();
            return List.of();
        });

        for (String query : new String[] {null, "", "   ", "a", " b ", "x".repeat(101)}) {
            ApiException e = failure(() -> service.search(query, null));
            assertEquals(HttpStatus.BAD_REQUEST, e.getStatus());
        }
        assertEquals(0, calls.get());
        // The limits themselves are allowed.
        service.search("ab", null);
        service.search("x".repeat(100), null);
        assertEquals(2, calls.get());
    }

    @Test
    @DisplayName("a country that is not a two-letter code is a 400")
    void badCountryIsRejected() {
        PlaceSearchService service = new PlaceSearchService((q, country) -> List.of());

        for (String country : new String[] {"KEN", "K", "k3", "ke;"}) {
            assertEquals(HttpStatus.BAD_REQUEST, failure(() -> service.search("Nairobi", country)).getStatus());
        }
    }

    @Test
    @DisplayName("an unreachable geocoder is a 503 that does not leak the cause")
    void geocoderFailureIsServiceUnavailable() {
        PlaceSearchService service = new PlaceSearchService((q, country) -> {
            throw new GeocodingUnavailableException("Nominatim answered HTTP 500");
        });

        ApiException e = failure(() -> service.search("Nairobi", null));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, e.getStatus());
        assertEquals("Place search is unavailable right now. Please try again shortly.", e.getMessage());
    }

    @Test
    @DisplayName("a failed lookup gives its slot back, so failures can never use up the cap")
    void failuresReleaseTheirSlot() {
        PlaceSearchService service = new PlaceSearchService((q, country) -> {
            throw new GeocodingUnavailableException("down");
        });

        for (int i = 0; i < PlaceSearchService.MAX_IN_FLIGHT * 3; i++) {
            // Always "unavailable", never "busy": the cap was not exhausted by earlier failures.
            assertEquals("Place search is unavailable right now. Please try again shortly.",
                    failure(() -> service.search("Nairobi", null)).getMessage());
        }
    }

    @Test
    @DisplayName("with the cap of lookups already waiting, the next one is told it is busy at once")
    void overTheCapIsBusyInsteadOfWaiting() throws Exception {
        int cap = PlaceSearchService.MAX_IN_FLIGHT;
        CountDownLatch started = new CountDownLatch(cap);
        CountDownLatch release = new CountDownLatch(1);
        PlaceSearchService service = new PlaceSearchService((q, country) -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return List.of(place("Nairobi, Kenya", -1.2921, 36.8219));
        });
        ExecutorService pool = Executors.newFixedThreadPool(cap);
        try {
            List<Future<List<PlaceSearchResult>>> waiting = new ArrayList<>();
            for (int i = 0; i < cap; i++) {
                waiting.add(pool.submit(() -> service.search("Nairobi", null)));
            }
            assertTrue(started.await(10, TimeUnit.SECONDS), "the lookups should all be in progress");

            ApiException busy = failure(() -> service.search("Mombasa", null));

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, busy.getStatus());
            assertEquals("Place search is busy. Please try again in a moment.", busy.getMessage());

            release.countDown();
            for (Future<List<PlaceSearchResult>> lookup : waiting) {
                assertEquals(1, lookup.get(10, TimeUnit.SECONDS).size());
            }
            // The slots come back once the lookups finish.
            assertEquals(1, service.search("Mombasa", null).size());
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }
}
