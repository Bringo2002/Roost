package com.roost.service;

import com.roost.service.NearbyFacilitiesService.Facility;
import com.roost.service.PlaceFinder.FoundPlace;
import com.roost.service.PlaceFinder.PlaceKind;
import com.roost.util.GeoUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Finds a listing's closest mall, hospital, supermarket, pharmacy and school
 * through {@link PlaceFinder} (OpenStreetMap's Nominatim, which the server can
 * reach). It is the source the app uses; the Overpass-based
 * {@link NearbyFacilitiesService} is not reachable from the server's address,
 * so nothing was ever stored.
 *
 * <p>The app shows a server list in place of its own Google lookup whenever the
 * server has any, so this list has to cover what renters use. These five are
 * the ones OpenStreetMap was checked to answer for a Nairobi neighbourhood; the
 * others the app can show (bank, restaurant, police, bus station, petrol
 * station) are added once they are checked the same way.
 *
 * <p>It does not find roads: Nominatim cannot list roads by class, so the
 * "closest major road" comes from another source.
 *
 * <p>A lookup is all or nothing: if any search fails, nothing is returned, so a
 * half-answer is never stored as the final one.
 */
@Service
@Primary
public class NominatimFacilitySource implements FacilitySource {

    private static final Logger log = LoggerFactory.getLogger(NominatimFacilitySource.class);

    /** How far a hospital or mall may be and still be worth showing. */
    static final int FAR_RADIUS_METERS = 3_000;
    /** How far an everyday place (supermarket, pharmacy, school) may be: walking distance. */
    static final int NEAR_RADIUS_METERS = 2_000;

    /** What to look for, the category the app shows it under, and how far out. */
    private record Search(PlaceKind kind, String category, int radiusMeters) {
    }

    private static final List<Search> SEARCHES = List.of(
            new Search(PlaceKind.MALL, "mall", FAR_RADIUS_METERS),
            new Search(PlaceKind.HOSPITAL, "hospital", FAR_RADIUS_METERS),
            new Search(PlaceKind.SUPERMARKET, "supermarket", NEAR_RADIUS_METERS),
            new Search(PlaceKind.PHARMACY, "pharmacy", NEAR_RADIUS_METERS),
            new Search(PlaceKind.SCHOOL, "school", NEAR_RADIUS_METERS));

    private final PlaceFinder placeFinder;

    public NominatimFacilitySource(PlaceFinder placeFinder) {
        this.placeFinder = placeFinder;
    }

    @Override
    public Optional<List<Facility>> lookup(double lat, double lng) {
        List<Facility> found = new ArrayList<>();
        try {
            for (Search search : SEARCHES) {
                nearest(search, lat, lng).ifPresent(found::add);
            }
        } catch (GeocodingUnavailableException e) {
            log.warn("Nearby places unavailable for ({}, {}): {}", lat, lng, e.getMessage());
            return Optional.empty();
        }
        found.sort(Comparator.comparingDouble(Facility::distanceMeters));
        return Optional.of(found);
    }

    private Optional<Facility> nearest(Search search, double lat, double lng)
            throws GeocodingUnavailableException {
        Facility best = null;
        for (FoundPlace place : placeFinder.findNear(search.kind(), lat, lng, search.radiusMeters())) {
            double distance = GeoUtils.haversineMeters(lat, lng, place.latitude(), place.longitude());
            if (distance > search.radiusMeters()) {
                continue; // the search area is a box, so its corners reach past the radius
            }
            if (best == null || distance < best.distanceMeters()) {
                best = new Facility(place.name(), search.category(), distance, place.latitude(), place.longitude());
            }
        }
        return Optional.ofNullable(best);
    }
}
