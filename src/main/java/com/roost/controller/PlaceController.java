package com.roost.controller;

import com.roost.dto.PlaceSearchResult;
import com.roost.exception.ApiException;
import com.roost.model.User;
import com.roost.service.PlaceSearchService;
import com.roost.service.RateLimiterService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;

/**
 * Lets a renter look up a place by name, to choose where to search for homes. Requires login like
 * the rest of the API, and each user is limited so one account cannot use up the shared
 * geocoder (see {@link PlaceSearchService}).
 */
@RestController
@RequestMapping("/api/places")
public class PlaceController {

    /** Renters search on submit, so a handful per sitting is normal; this leaves room for typos. */
    static final int MAX_SEARCHES = 30;
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final PlaceSearchService placeSearchService;
    private final RateLimiterService rateLimiterService;

    public PlaceController(PlaceSearchService placeSearchService, RateLimiterService rateLimiterService) {
        this.placeSearchService = placeSearchService;
        this.rateLimiterService = rateLimiterService;
    }

    /**
     * Places matching {@code q}, best match first, at most five. {@code country} is an optional
     * two-letter code that limits the search to one country.
     */
    @GetMapping("/search")
    public List<PlaceSearchResult> search(@RequestParam(required = false) String q,
                                          @RequestParam(required = false) String country,
                                          @AuthenticationPrincipal User user) {
        String key = "place-search:user:" + user.getId();
        if (rateLimiterService.isBlocked(key, MAX_SEARCHES, WINDOW)) {
            throw ApiException.tooManyRequests("Too many place searches. Please try again in a few minutes.");
        }
        rateLimiterService.record(key);
        return placeSearchService.search(q, country);
    }
}
