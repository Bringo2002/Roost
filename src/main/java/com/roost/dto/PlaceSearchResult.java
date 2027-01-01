package com.roost.dto;

import com.roost.service.GeocodedPlace;

/**
 * A place a renter can choose as the area to search in.
 *
 * @param name      the geocoder's full name for it, e.g. "London, Greater London, England, United Kingdom"
 * @param latitude  a representative point of the place
 * @param longitude a representative point of the place
 */
public record PlaceSearchResult(String name, double latitude, double longitude) {

    public static PlaceSearchResult from(GeocodedPlace place) {
        return new PlaceSearchResult(place.displayName(), place.latitude(), place.longitude());
    }
}
