package com.roost.service;

/**
 * One nearby place stored on a listing: its name, the category the app shows
 * it under (for example {@code mall} or {@code hospital}), and where it is.
 * Serialised as JSON into {@code Property.nearbyFacilities}, so renaming a
 * component changes what the app reads.
 *
 * @param name           the place's name
 * @param category       the category key the app maps to an icon and label
 * @param distanceMeters straight-line distance from the listing
 * @param lat            the place's latitude
 * @param lng            the place's longitude
 */
public record Facility(String name, String category, double distanceMeters, double lat, double lng) {
}
