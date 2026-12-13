package com.roost.service;

import com.roost.model.Property;
import com.roost.repository.PropertyRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;

/**
 * The one definition of "comparable listing" in the app. The fair-price line,
 * the market estimate, the below-market flag and the similar-listings list
 * all ask this class, so they cannot disagree about which listings a price is
 * being compared with.
 *
 * <p>A listing is comparable when it is published, has the same house type and
 * bedroom count, is in the same country (prices in different countries are
 * different currencies, so mixing them is meaningless), and was listed or
 * last confirmed within {@code risk.comparable-max-age-days} (a rent from
 * years ago says little about today's market). It must also be nearby: inside
 * a radius when the subject has coordinates, otherwise at the same location
 * text.
 */
@Component
public class ComparableListingFinder {

    /** Fewest comparables that make a price comparison worth showing. */
    public static final int MIN_COMPARABLES = 3;

    /** Upper bound on how many comparables any caller gets back. */
    public static final int MAX_COMPARABLES = 100;

    /**
     * Rows read for the bounding box before the exact distance is applied. The
     * box is larger than the circle, so this is generous; it only exists so a
     * very dense area cannot load an unbounded number of entities.
     */
    private static final int BOX_FETCH_LIMIT = 500;

    private static final double EARTH_RADIUS_KM = 6371.0;

    /** What the entity defaults a missing country to. */
    private static final String DEFAULT_COUNTRY = "KE";

    private final PropertyRepository propertyRepository;
    private final long maxAgeDays;
    private final Clock clock;

    @Autowired
    public ComparableListingFinder(PropertyRepository propertyRepository,
                                   @Value("${risk.comparable-max-age-days:365}") long maxAgeDays) {
        this(propertyRepository, maxAgeDays, Clock.systemDefaultZone());
    }

    ComparableListingFinder(PropertyRepository propertyRepository, long maxAgeDays, Clock clock) {
        this.propertyRepository = propertyRepository;
        this.maxAgeDays = maxAgeDays;
        this.clock = clock;
    }

    /**
     * Up to {@code limit} listings comparable with [subject], never including
     * the subject itself.
     *
     * <p>When the subject has coordinates, listings within [radiusKm] come
     * first, nearest first. If that finds fewer than {@link #MIN_COMPARABLES}
     * (a sparsely covered area, or neighbours not yet pinned), it falls back
     * to listings with exactly the same location text, which is a coarser
     * signal but better than none. Callers decide for themselves whether the
     * result is large enough to act on.
     */
    public List<Property> find(Property subject, double radiusKm, int limit) {
        // A brand-new listing has no id yet. A null would make "p.id <> :id"
        // unknown for every row and silently match nothing; -1 never matches.
        long excludeId = subject.getId() != null ? subject.getId() : -1L;
        String country = subject.getCountry() != null ? subject.getCountry() : DEFAULT_COUNTRY;
        LocalDateTime since = LocalDateTime.now(clock).minusDays(maxAgeDays);

        Double lat = subject.getLatitude();
        Double lng = subject.getLongitude();
        if (lat != null && lng != null) {
            List<Property> nearby = nearby(subject, country, lat, lng, radiusKm, since, excludeId, limit);
            if (nearby.size() >= MIN_COMPARABLES) {
                return nearby;
            }
        }

        return propertyRepository.findComparablesByLocation(
                subject.getHouseType(), subject.getBedrooms(), country, subject.getLocation(),
                since, excludeId, PageRequest.of(0, limit));
    }

    private List<Property> nearby(Property subject, String country, double lat, double lng,
                                  double radiusKm, LocalDateTime since, long excludeId, int limit) {
        double latDelta = Math.toDegrees(radiusKm / EARTH_RADIUS_KM);
        // A degree of longitude shrinks towards the poles; the floor keeps the
        // division sane for a (nonsensical) pin at the pole itself.
        double lngDelta = latDelta / Math.max(Math.cos(Math.toRadians(lat)), 0.01);

        List<Property> inBox = propertyRepository.findComparablesInBox(
                subject.getHouseType(), subject.getBedrooms(), country,
                lat - latDelta, lat + latDelta, lng - lngDelta, lng + lngDelta,
                since, excludeId, PageRequest.of(0, BOX_FETCH_LIMIT));

        return inBox.stream()
                .map(p -> new Candidate(p, distanceKm(lat, lng, p.getLatitude(), p.getLongitude())))
                .filter(c -> c.distanceKm() <= radiusKm)
                .sorted(Comparator.comparingDouble(Candidate::distanceKm))
                .limit(limit)
                .map(Candidate::property)
                .toList();
    }

    private record Candidate(Property property, double distanceKm) {}

    /**
     * Great-circle distance by the haversine formula. Unlike the
     * {@code acos} form it cannot leave the function's domain for two points
     * that are the same, or almost the same: the intermediate value is
     * clamped to [0, 1] before the square root.
     */
    static double distanceKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double clamped = Math.min(1.0, Math.max(0.0, a));
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(clamped));
    }
}
