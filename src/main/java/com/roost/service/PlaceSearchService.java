package com.roost.service;

import com.roost.dto.PlaceSearchResult;
import com.roost.exception.ApiException;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;

/**
 * Finds the places a renter's typed text could mean, so they can pick the area to search in
 * (for example London while they are still in Nairobi).
 *
 * <p>The geocoder behind this was built for a lister verifying one address, not for every
 * renter's search. It lets one lookup through every 1.1 seconds and makes the rest wait their
 * turn, with no limit on how many wait. So this class caps how many lookups may be waiting
 * at once and turns the overflow into a quick "busy" answer instead of a long hang. Repeats are
 * answered from the geocoder's own cache and never wait.
 */
@Service
public class PlaceSearchService {

    static final int MIN_QUERY_LENGTH = 2;
    static final int MAX_QUERY_LENGTH = 100;

    /**
     * Lookups allowed to be in progress at once. At one lookup per 1.1 seconds, the last of four
     * waits about four seconds, which is as long as a renter will wait.
     */
    static final int MAX_IN_FLIGHT = 4;

    private final Geocoder geocoder;
    private final Semaphore inFlight = new Semaphore(MAX_IN_FLIGHT);

    public PlaceSearchService(Geocoder geocoder) {
        this.geocoder = geocoder;
    }

    /**
     * @param query       the text the renter typed
     * @param countryCode a two-letter country code to restrict the search to, or null/blank for
     *                    anywhere in the world
     * @return up to five places, best match first; empty when nothing matches
     * @throws ApiException 400 for an unusable query or country, 503 when the lookup is busy or
     *                      the geocoder cannot be reached
     */
    public List<PlaceSearchResult> search(String query, String countryCode) {
        String text = query == null ? "" : query.trim().replaceAll("\\s+", " ");
        if (text.length() < MIN_QUERY_LENGTH || text.length() > MAX_QUERY_LENGTH) {
            throw ApiException.badRequest("q must be " + MIN_QUERY_LENGTH + " to " + MAX_QUERY_LENGTH + " characters");
        }
        String country = null;
        if (countryCode != null && !countryCode.isBlank()) {
            String code = countryCode.trim();
            if (!code.matches("[A-Za-z]{2}")) {
                throw ApiException.badRequest("country must be a two-letter code");
            }
            country = code.toUpperCase(Locale.ROOT);
        }
        if (!inFlight.tryAcquire()) {
            throw ApiException.serviceUnavailable("Place search is busy. Please try again in a moment.");
        }
        try {
            return geocoder.search(text, country).stream().map(PlaceSearchResult::from).toList();
        } catch (GeocodingUnavailableException e) {
            throw ApiException.serviceUnavailable("Place search is unavailable right now. Please try again shortly.");
        } finally {
            inFlight.release();
        }
    }
}
