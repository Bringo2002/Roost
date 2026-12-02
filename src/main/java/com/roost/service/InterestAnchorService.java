package com.roost.service;

import com.roost.model.ListingEventType;
import com.roost.repository.ListingEventRepository;
import com.roost.util.GeoUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Works out where a user is looking for a home, from what they have done
 * rather than where they are standing: someone living in Kileleshwa who
 * keeps saving and opening Muthaiga listings is interested in Muthaiga.
 *
 * <p>From the user's recent actions on listings that have coordinates:
 * <ol>
 *   <li>each action is worth its weight (application &gt; chat &gt; save &gt;
 *       click), faded by how long ago it was;</li>
 *   <li>a place counts once, at its strongest action, so opening one listing
 *       ten times cannot outweigh a save somewhere else (a place is an exact
 *       coordinate pair: listings in one building share it);</li>
 *   <li>places within a few kilometres of each other merge into one area;</li>
 *   <li>an area needs a minimum of evidence, so a single stray click does not
 *       move anyone's feed, and only the strongest few areas are kept.</li>
 * </ol>
 * A user with no history gets no anchors, which callers treat as "no
 * personal signal".
 */
@Service
public class InterestAnchorService {

    /** An area the user is interested in, with the evidence behind it. */
    public record Anchor(double latitude, double longitude, double weight) {}

    /** Passive IMPRESSION events are left out: they record what was shown, not what was wanted. */
    private static final List<String> SIGNAL_TYPES = List.of(
            ListingEventType.CLICK.name(), ListingEventType.SAVE.name(),
            ListingEventType.CHAT_STARTED.name(), ListingEventType.APPLICATION.name());

    private static final double MILLIS_PER_DAY = 86_400_000.0;

    private final ListingEventRepository listingEventRepository;
    private final ForYouSettings settings;

    public InterestAnchorService(ListingEventRepository listingEventRepository, ForYouSettings settings) {
        this.listingEventRepository = listingEventRepository;
        this.settings = settings;
    }

    /** The user's areas of interest as of {@code now}, strongest first; empty if there is no history. */
    public List<Anchor> anchorsFor(Long userId, Instant now) {
        List<ListingEventRepository.EngagementPoint> points = listingEventRepository.findEngagementPoints(
                userId, now.minus(Duration.ofDays(settings.windowDays())), SIGNAL_TYPES,
                PageRequest.of(0, settings.maxEvents()));

        Map<String, Place> strongestPerPlace = new HashMap<>();
        for (ListingEventRepository.EngagementPoint point : points) {
            double value = valueOf(point, now);
            if (value > 0) {
                strongestPerPlace.merge(point.getLatitude() + "," + point.getLongitude(),
                        new Place(point.getLatitude(), point.getLongitude(), value),
                        (a, b) -> a.value >= b.value ? a : b);
            }
        }

        List<Place> places = new ArrayList<>(strongestPerPlace.values());
        places.sort(Comparator.comparingDouble((Place p) -> p.value).reversed());

        List<Cluster> clusters = new ArrayList<>();
        for (Place place : places) {
            Cluster home = clusters.stream()
                    .filter(c -> c.distanceMetersTo(place) <= settings.clusterRadiusMeters())
                    .findFirst().orElse(null);
            if (home == null) {
                clusters.add(new Cluster(place));
            } else {
                home.add(place);
            }
        }

        return clusters.stream()
                .filter(c -> c.weight >= settings.minAnchorWeight())
                .sorted(Comparator.comparingDouble((Cluster c) -> c.weight).reversed())
                .limit(settings.maxAnchors())
                .map(c -> new Anchor(c.latitude(), c.longitude(), c.weight))
                .toList();
    }

    /** What one action is worth now: its weight, faded by its age. Unknown types are worth nothing. */
    private double valueOf(ListingEventRepository.EngagementPoint point, Instant now) {
        double weight = switch (point.getEventType()) {
            case "CLICK" -> settings.clickWeight();
            case "SAVE" -> settings.saveWeight();
            case "CHAT_STARTED" -> settings.chatWeight();
            case "APPLICATION" -> settings.applicationWeight();
            default -> 0.0;
        };
        double ageDays = Math.max(0.0, Duration.between(point.getCreatedAt(), now).toMillis() / MILLIS_PER_DAY);
        return weight * Math.exp(-ageDays / settings.decayDays());
    }

    private record Place(double latitude, double longitude, double value) {}

    /** Places merged into one area; its centre is the evidence-weighted mean of their coordinates. */
    private static final class Cluster {
        private double latitudeSum;
        private double longitudeSum;
        private double weight;

        Cluster(Place first) {
            add(first);
        }

        void add(Place place) {
            latitudeSum += place.latitude * place.value;
            longitudeSum += place.longitude * place.value;
            weight += place.value;
        }

        double latitude() {
            return latitudeSum / weight;
        }

        double longitude() {
            return longitudeSum / weight;
        }

        double distanceMetersTo(Place place) {
            return GeoUtils.haversineMeters(latitude(), longitude(), place.latitude, place.longitude);
        }
    }
}
