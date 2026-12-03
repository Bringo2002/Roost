package com.roost.service;

import com.roost.repository.ListingEventRepository;
import com.roost.repository.PropertyRepository;
import com.roost.repository.PropertyRepository.GeoPoint;
import com.roost.service.InterestAnchorService.Anchor;
import com.roost.util.GeoUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Orders published listings for one user's For You feed.
 *
 * <p>A listing is "of interest" when it lies within {@link #REACH_RADII} cluster
 * radii of one of the user's {@link Anchor}s (the areas their activity points
 * at, not where they are standing). Those come first, strongest anchor and
 * closest first, and a listing the user was already shown keeps only
 * {@link ForYouSettings#seenPenalty()} of its score. Everything else follows,
 * nearest to the user when their position is known and newest first otherwise,
 * so the feed never runs dry and never drops a listing that has no coordinates.
 *
 * <p>Returns the whole ordering as ids so the caller can page through it; it
 * reads at most {@link ForYouSettings#candidateLimit()} listings.
 */
@Service
public class ForYouRankingService {

    /** How many cluster radii away an anchor still counts as interest in a listing. */
    static final double REACH_RADII = 3.0;

    private final InterestAnchorService anchorService;
    private final ListingEventRepository listingEventRepository;
    private final PropertyRepository propertyRepository;
    private final ForYouSettings settings;

    public ForYouRankingService(InterestAnchorService anchorService, ListingEventRepository listingEventRepository,
                                PropertyRepository propertyRepository, ForYouSettings settings) {
        this.anchorService = anchorService;
        this.listingEventRepository = listingEventRepository;
        this.propertyRepository = propertyRepository;
        this.settings = settings;
    }

    /**
     * @param userId the signed-in user
     * @param lat    the user's current latitude, or null
     * @param lng    the user's current longitude, or null
     * @return listing ids, best first; empty when the user has no interest areas yet
     *         (the caller then falls back to the plain feed)
     */
    public List<Long> rankedIds(Long userId, Double lat, Double lng, Instant now) {
        List<Anchor> anchors = anchorService.anchorsFor(userId, now);
        if (anchors.isEmpty()) {
            return List.of();
        }
        Set<Long> seen = new HashSet<>(listingEventRepository.findImpressedPropertyIds(
                userId, now.minus(Duration.ofDays(settings.windowDays()))));
        List<GeoPoint> candidates = propertyRepository.findPublishedGeoPoints(
                PageRequest.of(0, settings.candidateLimit()));

        List<Scored> interesting = new ArrayList<>();
        List<GeoPoint> rest = new ArrayList<>();
        for (GeoPoint c : candidates) {
            double score = interestScore(c, anchors);
            if (score > 0) {
                interesting.add(new Scored(c.getId(), seen.contains(c.getId()) ? score * settings.seenPenalty() : score));
            } else {
                rest.add(c);
            }
        }
        // Equal scores keep the repository's newest-first order (the sort is stable).
        interesting.sort(Comparator.comparingDouble(Scored::score).reversed());
        if (lat != null && lng != null) {
            rest.sort(Comparator.comparingDouble(c -> hasCoordinates(c)
                    ? GeoUtils.haversineMeters(lat, lng, c.getLatitude(), c.getLongitude())
                    : Double.MAX_VALUE));
        }

        List<Long> ordered = new ArrayList<>(candidates.size());
        interesting.forEach(s -> ordered.add(s.id()));
        rest.forEach(c -> ordered.add(c.getId()));
        return ordered;
    }

    /** The strongest pull of any anchor on this listing, 0 when none is within reach or it has no coordinates. */
    private double interestScore(GeoPoint listing, List<Anchor> anchors) {
        if (!hasCoordinates(listing)) {
            return 0;
        }
        double radius = settings.clusterRadiusMeters();
        double best = 0;
        for (Anchor a : anchors) {
            double distance = GeoUtils.haversineMeters(
                    a.latitude(), a.longitude(), listing.getLatitude(), listing.getLongitude());
            if (distance <= REACH_RADII * radius) {
                best = Math.max(best, a.weight() * Math.exp(-distance / radius));
            }
        }
        return best;
    }

    private static boolean hasCoordinates(GeoPoint c) {
        return c.getLatitude() != null && c.getLongitude() != null;
    }

    private record Scored(Long id, double score) {}
}
