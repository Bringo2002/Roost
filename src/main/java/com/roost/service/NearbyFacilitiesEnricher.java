package com.roost.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.roost.repository.PropertyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Looks up a listing's nearby facilities and stores them.
 *
 * Deliberately NOT @Transactional: the lookup can spend tens of seconds in
 * place-search retries, and holding a database connection open for that would
 * starve the pool. The database is touched only at the very end, by one
 * short single-statement update.
 *
 * Shared by the after-GPS-verification listener and the backfill job, so
 * both behave identically.
 *
 * The places come from {@link FacilitySource}; the nearest major road, which
 * that source cannot find, is added here from the roads loaded in the database.
 */
@Component
public class NearbyFacilitiesEnricher {

    private static final Logger log = LoggerFactory.getLogger(NearbyFacilitiesEnricher.class);

    /** How far a major road may be and still be worth showing. */
    static final int ROAD_RADIUS_METERS = 5_000;
    private static final String ROAD = "road";

    private final FacilitySource facilitySource;
    private final PropertyRepository propertyRepository;
    private final MajorRoadFinder majorRoadFinder;
    private final ObjectMapper objectMapper = new ObjectMapper();

    public NearbyFacilitiesEnricher(FacilitySource facilitySource,
                                    PropertyRepository propertyRepository,
                                    MajorRoadFinder majorRoadFinder) {
        this.facilitySource = facilitySource;
        this.propertyRepository = propertyRepository;
        this.majorRoadFinder = majorRoadFinder;
    }

    /**
     * @return true if facilities (possibly an empty list, meaning
     *         "genuinely nothing nearby") were stored; false if the
     *         place lookup couldn't answer, in which case NOTHING is written so the
     *         listing stays eligible for the backfill to retry later.
     */
    public boolean enrich(Long propertyId, double lat, double lng) {
        Optional<List<Facility>> facilities = facilitySource.lookup(lat, lng);
        if (facilities.isEmpty()) {
            log.warn("Nearby facilities unavailable for property {}; leaving unset to retry later", propertyId);
            return false;
        }
        List<Facility> all = new ArrayList<>(facilities.get());
        try {
            addNearestRoad(propertyId, lat, lng, all);
        } catch (RuntimeException e) {
            // The roads could not be read. Storing the list without one would pass for "no road nearby".
            log.warn("Nearby road unavailable for property {}: {}; leaving unset to retry later",
                    propertyId, e.getMessage());
            return false;
        }
        try {
            String json = objectMapper.writeValueAsString(all);
            return propertyRepository.updateNearbyFacilities(propertyId, json) > 0;
        } catch (Exception e) {
            log.warn("Failed to store nearby facilities for property {}: {}", propertyId, e.getMessage());
            return false;
        }
    }

    /**
     * Adds the nearest major road within {@link #ROAD_RADIUS_METERS}, keeping the list nearest first. Does
     * nothing when the source already found a road, when the listing has no country, or when none is near.
     */
    private void addNearestRoad(Long propertyId, double lat, double lng, List<Facility> all) {
        if (all.stream().anyMatch(f -> ROAD.equals(f.category()))) {
            return;
        }
        Optional<String> country = propertyRepository.findCountryById(propertyId);
        if (country.isEmpty()) {
            return;
        }
        majorRoadFinder.nearest(country.get(), lat, lng, ROAD_RADIUS_METERS).ifPresent(road -> {
            all.add(new Facility(road.label(), ROAD, road.distanceMeters(), road.latitude(), road.longitude()));
            all.sort(Comparator.comparingDouble(Facility::distanceMeters));
        });
    }
}
