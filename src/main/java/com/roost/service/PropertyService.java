package com.roost.service;

import java.util.HashSet;
import java.util.Collection;
import java.util.ArrayList;
import com.roost.repository.VerificationDocumentRepository;
import com.roost.model.VerificationDocument;
import com.roost.exception.ApiException;
import com.roost.exception.PublicationPolicyException;
import com.roost.exception.PublicationViolation;
import com.roost.model.CommunityCheck;
import com.roost.model.NotificationType;
import com.roost.model.Property;
import com.roost.model.PropertyReport;
import com.roost.model.User;
import com.roost.repository.ApplicationRepository;
import com.roost.repository.AuthorityClaimRepository;
import com.roost.repository.CommunityCheckRepository;
import com.roost.repository.MoveInInspectionRepository;
import com.roost.repository.PropertyRepository;
import com.roost.repository.PropertyReportRepository;
import com.roost.repository.ReviewRepository;
import com.roost.repository.UserRepository;
import com.roost.util.GeoUtils;
import com.roost.event.GpsVerifiedEvent;
import com.roost.event.PropertyPhotosAddedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.regex.Pattern;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@Transactional
public class PropertyService {

    /** Statuses a landlord is allowed to set via updateProperty. UNDER_REVIEW
     *  is system-only (set by reports/admin). Any value outside this set is
     *  rejected to prevent arbitrary status injection. */
    private static final Set<String> LANDLORD_ALLOWED_STATUSES =
            Set.of("DRAFT", "PUBLISHED", "RENTED");

    /** What a new listing can start as. It can't begin rented or under review. */
    private static final Set<String> CREATE_ALLOWED_STATUSES = Set.of("DRAFT", "PUBLISHED");

    private static final Logger log = LoggerFactory.getLogger(PropertyService.class);

    private final PropertyRepository propertyRepository;
    private final UserRepository userRepository;
    private final ReviewRepository reviewRepository;
    private final PropertyReportRepository propertyReportRepository;
    private final CommunityCheckRepository communityCheckRepository;
    private final ApplicationRepository applicationRepository;
    private final FirebasePushService firebasePushService;
    private final FirebasePhoneAuthService firebasePhoneAuthService;
    private final PropertyRiskService propertyRiskService;
    private final ApplicationEventPublisher eventPublisher;
    private final GpsReadingPolicy gpsReadingPolicy;
    private final AddressAreaCheck addressAreaCheck;
    private final ComparableListingFinder comparableListingFinder;
    private final MoveInInspectionRepository moveInInspectionRepository;
    private final AuthorityClaimRepository authorityClaimRepository;
    private final FileDeletionQueue fileDeletionQueue;
    private final VerificationDocumentRepository verificationDocumentRepository;

    /** Three distinct people flagging the same listing is enough to pull
     *  it from public view pending an admin look, rather than waiting on
     *  someone to notice a report queue manually. Note this only governs
     *  auto-hide -- a single report already surfaces in the admin
     *  flagged queue for manual judgment, see findPropertiesWithUnreviewedReports. */
    private static final int REPORT_THRESHOLD = 3;

    /** Distinct tenants confirming a listing was fully accurate before
     *  it earns the Community Verified badge. */
    private static final int COMMUNITY_VERIFIED_THRESHOLD = 3;

    public PropertyService(PropertyRepository propertyRepository, UserRepository userRepository,
                            ReviewRepository reviewRepository, PropertyReportRepository propertyReportRepository,
                            CommunityCheckRepository communityCheckRepository, ApplicationRepository applicationRepository,
                            FirebasePushService firebasePushService,
                            PropertyRiskService propertyRiskService, ApplicationEventPublisher eventPublisher,
                            GpsReadingPolicy gpsReadingPolicy, AddressAreaCheck addressAreaCheck,
                            ComparableListingFinder comparableListingFinder,
                            MoveInInspectionRepository moveInInspectionRepository,
                            AuthorityClaimRepository authorityClaimRepository,
                            FileDeletionQueue fileDeletionQueue,
                            VerificationDocumentRepository verificationDocumentRepository,
                            FirebasePhoneAuthService firebasePhoneAuthService) {
        this.firebasePhoneAuthService = firebasePhoneAuthService;
        this.propertyRepository = propertyRepository;
        this.userRepository = userRepository;
        this.communityCheckRepository = communityCheckRepository;
        this.applicationRepository = applicationRepository;
        this.reviewRepository = reviewRepository;
        this.propertyReportRepository = propertyReportRepository;
        this.firebasePushService = firebasePushService;
        this.propertyRiskService = propertyRiskService;
        this.eventPublisher = eventPublisher;
        this.gpsReadingPolicy = gpsReadingPolicy;
        this.addressAreaCheck = addressAreaCheck;
        this.comparableListingFinder = comparableListingFinder;
        this.moveInInspectionRepository = moveInInspectionRepository;
        this.authorityClaimRepository = authorityClaimRepository;
        this.fileDeletionQueue = fileDeletionQueue;
        this.verificationDocumentRepository = verificationDocumentRepository;
    }

    /**
     * The entries in a listing's document list that this lister may not attach.
     *
     * <p>Documents are kept in private storage and a listing refers to each by a
     * {@code private-doc:<id>} reference. An entry is usable only if it is such a
     * reference to a document that still exists, belongs to this lister and is
     * property evidence rather than an identity document. Anything else, such as a
     * web address, is refused, unless the listing already held it before this
     * edit (so an older listing can still be saved without touching its files).
     *
     * @param user the lister saving the listing
     * @param documentUrls the document entries the lister sent
     * @param alreadyAccepted the entries the stored listing already holds
     * @return the entries that must be refused; empty when all are usable
     */
    public List<String> unusableDocuments(User user, Collection<String> documentUrls,
                                          Collection<String> alreadyAccepted) {
        List<String> refused = new ArrayList<>();
        if (documentUrls == null) {
            return refused;
        }
        Set<Long> ids = new HashSet<>();
        for (String entry : documentUrls) {
            if (entry == null || entry.isBlank()
                    || (alreadyAccepted != null && alreadyAccepted.contains(entry))) {
                continue;
            }
            Long id = MediaUrlPolicy.privateDocumentId(entry);
            if (id != null) {
                ids.add(id);
            }
        }
        Set<Long> usable = new HashSet<>();
        if (!ids.isEmpty()) {
            for (VerificationDocument d : verificationDocumentRepository.findAllById(ids)) {
                if (d.getDeletedAt() == null
                        && d.getOwner() != null && d.getOwner().getId() != null
                        && d.getOwner().getId().equals(user.getId())
                        && d.getDocType() != null && !d.getDocType().isIdentity()) {
                    usable.add(d.getId());
                }
            }
        }
        for (String entry : documentUrls) {
            if (entry == null || entry.isBlank()
                    || (alreadyAccepted != null && alreadyAccepted.contains(entry))) {
                continue;
            }
            Long id = MediaUrlPolicy.privateDocumentId(entry);
            if (id == null || !usable.contains(id)) {
                refused.add(entry);
            }
        }
        return refused;
    }

    /**
     * Populates the (not persisted) averageRating/reviewCount fields on a
     * property before it's returned to a caller. Every public method below
     * that hands back a Property or List<Property> to the controller routes
     * through this, so callers never need to remember to call it themselves.
     * Deliberately NOT applied in getPendingPhotoReview/approvePhotos (the
     * admin photo-review queue never populated ratings before this refactor
     * either) or in the internal getPropertyById used for ownership checks.
     */
    private Property populateRatings(Property property) {
        if (property != null) {
            Double avg = reviewRepository.findAverageRatingByProperty(property);
            Long count = reviewRepository.countByProperty(property);
            property.setAverageRating(avg != null ? avg : 0.0);
            property.setReviewCount(count != null ? count : 0L);
        }
        return property;
    }

    private List<Property> populateRatings(List<Property> properties) {
        if (properties == null || properties.isEmpty()) {
            return properties;
        }
        List<Long> ids = properties.stream().map(Property::getId).toList();
        Map<Long, ReviewRepository.PropertyRatingSummary> summaries = reviewRepository
                .findRatingSummariesByPropertyIds(ids).stream()
                .collect(Collectors.toMap(ReviewRepository.PropertyRatingSummary::getPropertyId, s -> s));
        for (Property p : properties) {
            ReviewRepository.PropertyRatingSummary s = summaries.get(p.getId());
            p.setAverageRating(s != null ? s.getAvgRating() : 0.0);
            p.setReviewCount(s != null ? s.getReviewCount() : 0L);
        }
        return properties;
    }

    /**
     * One page of the public feed: PUBLISHED listings only, with no
     * availability requirement. With a position, pinned listings are
     * limited to the same {@link #FILTER_DISTANCE_SORT_BBOX_KM} km area the
     * filtered search uses, nearest first, so browsing in one city does not
     * walk into listings pinned in another. A listing with no coordinates
     * is kept and sorted last: it cannot be placed, and dropping it would
     * hide it from every located browse. With no position the feed is
     * newest-first and worldwide.
     */
    public List<Property> getAllProperties(Double lat, Double lng, Pageable pageable) {
        if (lat == null || lng == null) {
            return populateRatings(propertyRepository.findByStatusPublishedPaged(pageable));
        }
        BoundingBox area = BoundingBox.around(lat, lng, FILTER_DISTANCE_SORT_BBOX_KM);
        return populateRatings(propertyRepository.findByStatusPublishedPagedSortedByDistance(
                lat, lng, area.minLat(), area.maxLat(), area.minLng(), area.maxLng(), pageable));
    }

    /**
     * One page of the public feed limited to one country: nearest first with a
     * position, otherwise newest first. Another country's listings never
     * appear, however close they are.
     *
     * @param country two-letter upper-case country code
     */
    public List<Property> getAllPropertiesInCountry(String country, Double lat, Double lng, Pageable pageable) {
        if (lat == null || lng == null) {
            return populateRatings(propertyRepository.findPublishedInCountryPaged(country, pageable));
        }
        return populateRatings(propertyRepository.findPublishedInCountryPagedSortedByDistance(
                country, lat, lng, pageable));
    }

    /**
     * Backs the public host-profile page: a given owner's PUBLISHED
     * listings only, paginated. Deliberately separate from
     * getPropertiesByOwner (the landlord's own dashboard), which returns
     * every status -- a visitor viewing someone else's profile must never
     * see their drafts/unpublished listings.
     */
    public List<Property> getPublishedPropertiesByOwner(Long ownerId, Pageable pageable) {
        return populateRatings(propertyRepository.findByOwnerIdAndStatusPublishedPaged(ownerId, pageable));
    }

    public Property addProperty(Property property) {
        assertWithinLimits(property);
        if (property.getStatus() == null || property.getStatus().isBlank()) {
            property.setStatus("PUBLISHED");
        }
        // Updates already refuse a status a landlord may not set; creation has
        // to as well, or POST is a way around that check.
        if (!CREATE_ALLOWED_STATUSES.contains(property.getStatus())) {
            throw ApiException.badRequest(
                    "Invalid status '" + property.getStatus()
                    + "'. A new listing can be created as: " + CREATE_ALLOWED_STATUSES);
        }
        // A retry of a create that already went through: the app sends the same
        // key again after a timeout, so this is the same listing, not a new one.
        // Apply the latest state to it, which is what the retry was trying to save.
        String requestId = property.getClientRequestId() == null || property.getClientRequestId().isBlank()
                ? null : property.getClientRequestId().trim();
        property.setClientRequestId(requestId);
        if (requestId != null && property.getOwner() != null) {
            Optional<Property> earlier = propertyRepository
                    .findByOwnerIdAndClientRequestId(property.getOwner().getId(), requestId);
            if (earlier.isPresent()) {
                return updateProperty(earlier.get().getId(), property);
            }
        }
        if ("PUBLISHED".equals(property.getStatus())) {
            assertPublishable(property);
        }
        if (property.getListedAt() == null) {
            property.setListedAt(LocalDateTime.now());
        }
        if (property.getLastConfirmedAt() == null) {
            property.setLastConfirmedAt(LocalDateTime.now());
        }

        // Server-generated endorsement token -- never trust a client-
        // supplied value, since possession of the token is the only
        // credential for the public endorsement endpoint.
        property.setEndorsementToken(UUID.randomUUID().toString());

        recomputeVerification(property);
        // Risk flags need a real id for the report/community-check
        // lookups below (they compare by entity reference, which a
        // not-yet-persisted property can't satisfy) -- save first to
        // get one assigned, then recompute and save again. Report and
        // community-check counts will trivially be zero for a listing
        // that was just created, but the price-outlier check still
        // needs to run immediately: a suspiciously-cheap new listing is
        // exactly the case this exists to catch, not something that
        // should wait for a later edit or the first report.
        Property saved = propertyRepository.save(property);
        propertyRiskService.recompute(saved);
        Property result = populateRatings(propertyRepository.save(saved));
        publishPhotosAdded(property, Set.of());
        return result;
    }

    /** The distinct, non-blank photo URLs of a listing: the cover image and the gallery. */
    private static Set<String> photoUrls(Property property) {
        Set<String> urls = new LinkedHashSet<>();
        if (property.getImageUrl() != null && !property.getImageUrl().isBlank()) {
            urls.add(property.getImageUrl());
        }
        if (property.getImageUrls() != null) {
            for (String url : property.getImageUrls()) {
                if (url != null && !url.isBlank()) {
                    urls.add(url);
                }
            }
        }
        return urls;
    }

    /** Announces the listing's photos that are not in {@code before}, so thumbnails get made for them. */
    private void publishPhotosAdded(Property property, Set<String> before) {
        List<String> added = photoUrls(property).stream().filter(url -> !before.contains(url)).toList();
        if (!added.isEmpty()) {
            eventPublisher.publishEvent(new PropertyPhotosAddedEvent(added));
        }
    }

    /**
     * Rejects a listing that exceeds {@link ListingLimits}. Applies to drafts
     * as well as published listings, since both are stored.
     *
     * @throws PublicationPolicyException listing every limit that is exceeded
     */
    private static void assertWithinLimits(Property property) {
        List<PublicationViolation> violations = ListingLimits.validate(property);
        if (!violations.isEmpty()) {
            throw new PublicationPolicyException(violations);
        }
    }

    /**
     * Server-side enforcement of {@link PublicationPolicy}, called on every
     * route that can leave a listing public (create, edit, dashboard
     * publish). The client wizard validates the same rules for immediate
     * feedback, but a client-side check alone can always be bypassed by
     * calling the API directly, so the rules also have to be enforced here.
     *
     * @throws PublicationPolicyException listing every requirement that is not met
     */
    private void assertPublishable(Property property) {
        List<PublicationViolation> violations = PublicationPolicy.validate(property);
        if (!violations.isEmpty()) {
            throw new PublicationPolicyException(violations);
        }
    }

    /**
     * Recomputes the "Verified" badge from the three v1 signals: owner's
     * phone verified, GPS location genuinely confirmed on-site
     * (gpsVerified -- see verifyGpsLocation), photos admin-approved. The
     * rule itself lives in {@link PropertyVerification}, the one place it
     * is defined. Called whenever any underlying signal could have changed
     * -- never set verified directly from client input.
     */
    private void recomputeVerification(Property property) {
        property.setVerified(PropertyVerification.from(property).badgeEarned());
    }

    /** How far the pin may move before an existing GPS verification no
     *  longer applies and has to be redone. Small on purpose: just enough to
     *  absorb rounding when the same coordinates are saved again, so that
     *  any real move needs re-verifying. (How close a reading must be to
     *  pass is {@link GpsReadingPolicy}'s job.) */
    private static final double PIN_MOVE_TOLERANCE_METERS = 5.0;

    /**
     * Confirms the owner is (or very recently was) physically at the
     * property by comparing their device's live position against the
     * listing's pinned coordinates. Replaces the old placeholder check
     * that only tested whether latitude/longitude were non-null, which
     * anyone could satisfy by dropping a map pin from anywhere -- this
     * one actually requires standing there.
     */
    public Property verifyGpsLocation(Long propertyId, GpsReading reading) {
        Property property = getPropertyById(propertyId);
        if (property.getLatitude() == null || property.getLongitude() == null) {
            throw ApiException.badRequest("This listing doesn't have a pinned location yet.");
        }

        // The server decides: the reading has to be fresh and precise, and
        // close enough once its own accuracy radius is taken into account.
        GpsReadingPolicy.Verdict verdict = gpsReadingPolicy.evaluate(
                property.getLatitude(), property.getLongitude(), reading, System.currentTimeMillis());
        switch (verdict.outcome()) {
            case INVALID -> throw ApiException.badRequest(
                    "We couldn't read your location. Please update the Roost app and try again.");
            case STALE -> throw ApiException.badRequest(
                    "Your location reading is out of date. Please try again.");
            case TOO_INACCURATE -> throw ApiException.badRequest(
                    "Your GPS signal isn't precise enough yet. Move to a spot with a clearer view of the sky and try again.");
            case TOO_FAR -> throw ApiException.badRequest(String.format(
                    "You're about %.0fm from the listed location. Move closer and try again.",
                    verdict.distanceMeters()));
            case PASS -> { }
        }

        // Being at the pin proves little if the pin itself can be anywhere, so
        // the pin must also fall in the area the listing's address names,
        // as geocoded by the server rather than supplied by the client.
        String address = property.getLocation();
        if (address == null || address.isBlank()) {
            throw ApiException.badRequest(
                    "Add the listing's location (neighbourhood and town) before verifying.");
        }
        switch (addressAreaCheck.check(
                address, property.getCountry(), property.getLatitude(), property.getLongitude())) {
            case MATCHES, SKIPPED -> { }
            case OUTSIDE_AREA -> throw ApiException.badRequest(
                    "This listing's address (\"" + address + "\") doesn't match where it is pinned. "
                            + "Check the address, or verify from the property itself.");
            case NOT_FOUND -> throw ApiException.badRequest(
                    "We couldn't find \"" + address + "\" on the map. Add the neighbourhood and town "
                            + "(for example \"Kilimani, Nairobi\") and try again.");
            case UNAVAILABLE -> throw ApiException.serviceUnavailable(
                    "We couldn't check the address just now. Please try again in a few minutes.");
        }

        property.setGpsVerified(true);
        property.setGpsVerifiedAt(LocalDateTime.now());
        recomputeVerification(property);

        Property saved = propertyRepository.save(property);

        // Nearby facilities are a nice-to-have shown on the listing, not
        // something the verification request itself should wait on --
        // OpenStreetMap is a free, best-effort third party with no SLA and
        // a rate limit. Publish an event instead of calling it here;
        // NearbyFacilitiesUpdateListener picks it up asynchronously once
        // this transaction has committed and populates the field
        // out-of-band. See that class for the full rationale.
        eventPublisher.publishEvent(
                new GpsVerifiedEvent(saved.getId(), saved.getLatitude(), saved.getLongitude()));

        return populateRatings(saved);
    }

    /** Great-circle distance between two coordinates, in meters. */
    // Distance math now lives in GeoUtils (shared with NominatimFacilitySource).

    /** Re-checks verification for every listing owned by [owner] -- called
     *  when their phone verification status changes, since that's a
     *  signal that lives outside any single property update. */
    public void recomputeVerificationForOwner(User owner) {
        List<Property> properties = propertyRepository.findByOwner(owner);
        for (Property p : properties) {
            recomputeVerification(p);
        }
        propertyRepository.saveAll(properties);
    }

    public List<Property> getPropertiesByOwner(User owner) {
        return populateRatings(propertyRepository.findByOwnerOrderByIdDesc(owner));
    }

    /** Filter values accepted by {@link #getMyListingsPage}; they mirror the
     *  landlord dashboard's filter chips and the predicates in
     *  PropertyRepository#findOwnerListingsPage. */
    public static final java.util.Set<String> MY_LISTING_FILTERS =
            java.util.Set.of("ALL", "PUBLISHED", "DRAFT", "RENTED");

    /** One page of an owner's listings plus whole-portfolio counts. */
    public record MyListingsPage(
            org.springframework.data.domain.Slice<Property> listings,
            PropertyRepository.OwnerListingCounts counts) {
    }

    /** Backs GET /api/v2/properties/my-listings. Ratings are deliberately not
     *  populated -- the dashboard list doesn't show them, and skipping it
     *  saves a query per page. The caller is responsible for clamping
     *  page/size; `filter` is validated here since it's business input. */
    @Transactional(readOnly = true)
    public MyListingsPage getMyListingsPage(User owner, String filter, int page, int size) {
        String normalized = filter == null || filter.isBlank()
                ? "ALL"
                : filter.trim().toUpperCase(java.util.Locale.ROOT);
        if (!MY_LISTING_FILTERS.contains(normalized)) {
            throw ApiException.badRequest(
                    "Unknown filter '" + filter + "'. Expected one of: ALL, PUBLISHED, DRAFT, RENTED");
        }
        var listings = propertyRepository.findOwnerListingsPage(
                owner, normalized, org.springframework.data.domain.PageRequest.of(page, size));
        return new MyListingsPage(listings, propertyRepository.countOwnerListings(owner));
    }

    /** 1 degree of latitude is ~111.32km everywhere; 1 degree of
     *  longitude shrinks toward the poles by a factor of cos(latitude).
     *  Used to build a cheap bounding box for spatial queries -- see the
     *  comment on findNearby for why. */
    private static final double KM_PER_DEGREE_LATITUDE = 111.32;

    /**
     * Maximum radius (km) used for the distance-sorted filter's
     * bounding-box pre-filter. This caps which rows pay for the
     * expensive trig distance calculation — listings beyond this box
     * are excluded from the result set entirely.  200km is generous
     * enough to cover a large metropolitan area and its suburbs in
     * any geography; a user searching for nearby apartments does not
     * need distance-sorted results from 300km+ away.  Configurable
     * here rather than buried in a query string so it can be tuned
     * without touching SQL.
     */
    private static final double FILTER_DISTANCE_SORT_BBOX_KM = 200.0;

    /** Pre-computed lat/lng bounds for a cheap rectangular pre-filter. */
    record BoundingBox(double minLat, double maxLat, double minLng, double maxLng) {

        /** Computes a bounding box around (lat, lng) with the given
         *  radius in km.  Always a superset of the true circle, so
         *  it never excludes a row that a subsequent trig distance
         *  check would accept. */
        static BoundingBox around(double lat, double lng, double radiusKm) {
            double latDelta = radiusKm / KM_PER_DEGREE_LATITUDE;
            // Clamp so a search near the poles can't divide by ~0
            // and blow the longitude bound out to infinity.
            double cosLat = Math.max(Math.cos(Math.toRadians(lat)), 0.01);
            double lngDelta = radiusKm / (KM_PER_DEGREE_LATITUDE * cosLat);
            return new BoundingBox(
                    lat - latDelta, lat + latDelta,
                    lng - lngDelta, lng + lngDelta);
        }
    }

    public List<Property> getNearby(double lat, double lng, double radiusKm, Pageable pageable) {
        BoundingBox bb = BoundingBox.around(lat, lng, radiusKm);
        return populateRatings(propertyRepository.findNearby(
                lat, lng, radiusKm,
                bb.minLat(), bb.maxLat(),
                bb.minLng(), bb.maxLng(),
                pageable));
    }

    /** Max free-text words `q` is split into -- see
     *  PropertyRepository's filterProperties/filterPropertiesSortedByDistance
     *  doc for why this has to be a fixed number of query parameters
     *  rather than a truly variable-length list. Six is generous for a
     *  real search phrase ("2 bedroom kilimani near yaya centre" is 6
     *  words after "bedroom"/numbers are pulled out client-side);
     *  anything beyond that is silently dropped rather than rejected,
     *  the same fail-open spirit as the rest of this endpoint. */
    private static final int MAX_SEARCH_TOKENS = 6;

    /** Letters and digits in any script. Punctuation, emoji, and extra
     *  spaces are separators, not tokens. */
    private static final Pattern SEARCH_TOKEN_SPLIT = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Words to ignore even though the client-side parser already
     *  strips most of them -- kept here too since `q` can also arrive
     *  from a caller that didn't run it through PropertySearch (a
     *  future API consumer, a manual test, `curl`). Small and
     *  deliberately conservative: better to search an extra filler
     *  word than to silently drop something a listing actually needs
     *  to match. */
    private static final java.util.Set<String> SEARCH_STOP_WORDS = java.util.Set.of(
            "a", "an", "the", "and", "or", "for", "to", "of", "in", "at", "on",
            "near", "nearby", "around", "by", "with", "rent", "rental", "rentals",
            "apartment", "apartments", "house", "houses", "home", "homes",
            "flat", "flats", "unit", "units", "place", "room", "rooms",
            // Opinion and request words people type that no listing text
            // contains. With every word required, one of these used to
            // empty the whole result list.
            "cheap", "cheaper", "cheapest", "affordable", "budget", "nice", "good", "great",
            "best", "beautiful", "lovely", "modern", "spacious", "available",
            "looking", "need", "want", "find", "show", "me", "my", "please", "any", "some",
            // Swahili filler: house, to rent, cheap, for, of.
            "nyumba", "kupanga", "nafuu", "kwa", "ya");

    /** Plural property-type nouns folded to the singular that listing text
     *  and house types use. A blanket "strip the s" is deliberately not done:
     *  place names such as Westlands and Parklands end in s, and the
     *  area-escape rule compares whole words. */
    private static final Map<String, String> SEARCH_PLURAL_FOLDS = Map.ofEntries(
            Map.entry("bedsitters", "bedsitter"),
            Map.entry("studios", "studio"),
            Map.entry("bungalows", "bungalow"),
            Map.entry("maisonettes", "maisonette"),
            Map.entry("townhouses", "townhouse"),
            Map.entry("villas", "villa"),
            Map.entry("penthouses", "penthouse"),
            Map.entry("cottages", "cottage"),
            Map.entry("gardens", "garden"),
            Map.entry("balconies", "balcony"));

    /**
     * Splits a raw free-text search string into up to
     * {@link #MAX_SEARCH_TOKENS} lowercase words, padded to exactly that
     * many entries with nulls (a null token param means "no constraint"
     * in the repository query -- see its doc).
     *
     * <p>Unicode letters and digits are kept, so a search for "São Paulo"
     * still contains those words. Punctuation, emoji, and repeated spaces
     * are separators. A token shorter than two characters is dropped: a
     * single letter would match almost every listing through
     * {@code LIKE '%a%'}. Duplicate and stop-word tokens are dropped, and
     * an all-filler query like "a house for rent" ends up with zero real
     * tokens (every slot null), matching everything rather than nothing.
     */
    static String[] tokenizeSearchQuery(String q) {
        String[] tokens = new String[MAX_SEARCH_TOKENS];
        if (q == null || q.isBlank()) return tokens;

        String normalized = Normalizer.normalize(q, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String word : SEARCH_TOKEN_SPLIT.split(normalized)) {
            if (word.length() < 2 || SEARCH_STOP_WORDS.contains(word)) continue;
            seen.add(SEARCH_PLURAL_FOLDS.getOrDefault(word, word));
            if (seen.size() >= MAX_SEARCH_TOKENS) break;
        }
        int i = 0;
        for (String word : seen) tokens[i++] = word;
        return tokens;
    }

    /**
     * Paginated + optionally distance-sorted variant, used once a client
     * asks for a specific page (search_page.dart's infinite scroll).
     * Sorts by distance from (lat, lng) when both are provided, otherwise
     * newest-first -- see the two repository queries this dispatches to.
     *
     * <p>When distance-sorting, a bounding box of
     * {@link #FILTER_DISTANCE_SORT_BBOX_KM} km is applied around the
     * user's position so the expensive trig distance calculation only
     * runs on listings within a relevant geographic area, not every
     * geocoded row in the database.
     *
     * <p>[q] is the free-text remainder of the user's search box (after the
     * client already pulled out price/house-type/etc. into the typed
     * params above) -- see PropertyRepository for what it matches
     * against and tokenizeSearchQuery for how it's split up.
     *
     * <p>With a text query and no explicit sort, rows are ordered by
     * relevance (exact title and location above a description mention),
     * then by distance when a position is known, then by id. The position
     * still limits the area, except a listing whose location, building
     * name, or exact title is what was typed: that listing is returned
     * even when it sits outside the area, so a search for another city
     * is not trapped by the device location.
     *
     * <p>A close typo is tried only when this first page came back empty
     * and a token is at least six characters. If that finds nothing and the
     * query has two or more words, one word is dropped at a time (last typed
     * first) and the first attempt with results is returned. The exact query
     * stays a substring match so it can use the trigram indexes.
     */
    public List<Property> filter(String houseType, Double minPrice, Double maxPrice, Integer bedrooms,
                                 Boolean furnished, Boolean parking, Boolean wifi, Boolean water,
                                 Boolean security, Boolean verified, String q,
                                 Double lat, Double lng, Pageable pageable) {
        String[] t = tokenizeSearchQuery(q);
        List<Property> results;
        Double minLat = null, maxLat = null, minLng = null, maxLng = null;
        if (lat != null && lng != null) {
            BoundingBox bb = BoundingBox.around(lat, lng, FILTER_DISTANCE_SORT_BBOX_KM);
            minLat = bb.minLat();
            maxLat = bb.maxLat();
            minLng = bb.minLng();
            maxLng = bb.maxLng();
            results = propertyRepository.filterPropertiesSortedByDistance(houseType, minPrice, maxPrice, bedrooms,
                    furnished, parking, wifi, water, security, verified,
                    t[0], t[1], t[2], t[3], t[4], t[5], lat, lng,
                    minLat, maxLat, minLng, maxLng,
                    pageable);
        } else if (t[0] != null) {
            results = propertyRepository.filterPropertiesByRelevance(houseType, minPrice, maxPrice, bedrooms,
                    furnished, parking, wifi, water, security, verified,
                    t[0], t[1], t[2], t[3], t[4], t[5],
                    null, null, null, null,
                    org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()));
        } else {
            results = propertyRepository.filterProperties(houseType, minPrice, maxPrice, bedrooms,
                    furnished, parking, wifi, water, security, verified,
                    t[0], t[1], t[2], t[3], t[4], t[5],
                    null, null, null, null,
                    org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), PropertySort.NEWEST.order()));
        }
        results = typosIfExactMissed(results, t, pageable, houseType, minPrice, maxPrice, bedrooms,
                furnished, parking, wifi, water, security, verified, minLat, maxLat, minLng, maxLng);
        return populateRatings(results);
    }

    /**
     * Paginated search ordered by the stored ranking score (see
     * ListingRankingFormula and ListingRankingTask) instead of newest-first.
     * Same filters and free-text matching as the {@code filter} overload above.
     *
     * <p>When both lat and lng are given, only listings inside the same
     * {@link #FILTER_DISTANCE_SORT_BBOX_KM} km area the nearest-first search uses are
     * ranked. Without that bound the ranking spans every city, so a renter in
     * Nairobi could be shown the top-scored listing in another country. The
     * position bounds the area only; it does not affect the order. With no
     * position there is no bound, as before.
     */
    public List<Property> filterRecommended(String houseType, Double minPrice, Double maxPrice, Integer bedrooms,
                                            Boolean furnished, Boolean parking, Boolean wifi, Boolean water,
                                            Boolean security, Boolean verified, String q,
                                            Double lat, Double lng, Pageable pageable) {
        String[] t = tokenizeSearchQuery(q);
        BoundingBox area = areaAround(lat, lng);
        List<Property> results = propertyRepository.filterPropertiesRecommended(
                houseType, minPrice, maxPrice, bedrooms,
                furnished, parking, wifi, water, security, verified,
                t[0], t[1], t[2], t[3], t[4], t[5],
                area == null ? null : area.minLat(), area == null ? null : area.maxLat(),
                area == null ? null : area.minLng(), area == null ? null : area.maxLng(),
                ListingRankingFormula.UNSCORED_SCORE, pageable);
        results = typosIfExactMissed(results, t, pageable, houseType, minPrice, maxPrice, bedrooms,
                furnished, parking, wifi, water, security, verified,
                area == null ? null : area.minLat(), area == null ? null : area.maxLat(),
                area == null ? null : area.minLng(), area == null ? null : area.maxLng());
        return populateRatings(results);
    }

    /**
     * Paginated search in one of the explicit {@link PropertySort} orders other than
     * RECOMMENDED (which has its own query, see {@link #filterRecommended}). Same
     * filters and free-text matching as {@link #filter}.
     *
     * <p>Unlike the default order, lat/lng never sort here; when both are given
     * they only bound the area to the same {@link #FILTER_DISTANCE_SORT_BBOX_KM} km
     * the other orders use, so switching order re-sorts the same set of listings.
     */
    public List<Property> filterOrdered(String houseType, Double minPrice, Double maxPrice, Integer bedrooms,
                                        Boolean furnished, Boolean parking, Boolean wifi, Boolean water,
                                        Boolean security, Boolean verified, String q,
                                        Double lat, Double lng, PropertySort sort, Pageable pageable) {
        if (sort == PropertySort.RECOMMENDED) {
            throw new IllegalArgumentException("RECOMMENDED is ranked by filterRecommended, not sorted here");
        }
        String[] t = tokenizeSearchQuery(q);
        BoundingBox area = areaAround(lat, lng);
        List<Property> results = propertyRepository.filterProperties(
                houseType, minPrice, maxPrice, bedrooms,
                furnished, parking, wifi, water, security, verified,
                t[0], t[1], t[2], t[3], t[4], t[5],
                area == null ? null : area.minLat(), area == null ? null : area.maxLat(),
                area == null ? null : area.minLng(), area == null ? null : area.maxLng(),
                org.springframework.data.domain.PageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort.order()));
        results = typosIfExactMissed(results, t, pageable, houseType, minPrice, maxPrice, bedrooms,
                furnished, parking, wifi, water, security, verified,
                area == null ? null : area.minLat(), area == null ? null : area.maxLat(),
                area == null ? null : area.minLng(), area == null ? null : area.maxLng());
        return populateRatings(results);
    }

    /**
     * Runs the typo query only for an empty first page that contains a token
     * long enough to be a safe typo. Later pages stay exact, so a typo cannot
     * repeat at the top of page two.
     */
    private List<Property> typosIfExactMissed(List<Property> exact, String[] tokens, Pageable pageable,
                                              String houseType, Double minPrice, Double maxPrice, Integer bedrooms,
                                              Boolean furnished, Boolean parking, Boolean wifi, Boolean water,
                                              Boolean security, Boolean verified,
                                              Double minLat, Double maxLat, Double minLng, Double maxLng) {
        if (pageable.getPageNumber() != 0 || !exact.isEmpty()) {
            return exact;
        }
        var firstPage = org.springframework.data.domain.PageRequest.of(0, pageable.getPageSize());
        if (hasTypoCandidate(tokens)) {
            List<Property> typo = propertyRepository.filterPropertiesFuzzy(houseType, minPrice, maxPrice, bedrooms,
                    furnished, parking, wifi, water, security, verified,
                    tokens[0], tokens[1], tokens[2], tokens[3], tokens[4], tokens[5],
                    minLat, maxLat, minLng, maxLng, firstPage);
            if (!typo.isEmpty()) return typo;
        }
        // Last resort for an empty first page: every word was required, so
        // one word nothing contains ("gorgeous") hid listings that match the
        // rest. Drop one word at a time, last typed first, and return the
        // first attempt that finds something. At most six extra queries, and
        // only on an empty first page.
        int words = 0;
        for (String token : tokens) if (token != null) words++;
        if (words < 2) return exact;
        for (int drop = tokens.length - 1; drop >= 0; drop--) {
            if (tokens[drop] == null) continue;
            String[] rest = new String[tokens.length];
            int n = 0;
            for (int i = 0; i < tokens.length; i++) {
                if (i != drop && tokens[i] != null) rest[n++] = tokens[i];
            }
            List<Property> relaxed = propertyRepository.filterPropertiesFuzzy(houseType, minPrice, maxPrice,
                    bedrooms, furnished, parking, wifi, water, security, verified,
                    rest[0], rest[1], rest[2], rest[3], rest[4], rest[5],
                    minLat, maxLat, minLng, maxLng, firstPage);
            if (!relaxed.isEmpty()) return relaxed;
        }
        return exact;
    }

    /** A token shorter than this is not a typo candidate. Five-letter words
     *  collide too often ("house" and "horse" are one edit apart). */
    private static boolean hasTypoCandidate(String[] tokens) {
        for (String token : tokens) {
            if (token != null && token.length() >= 6) return true;
        }
        return false;
    }

    /** The search area around a position, or null when the position is not fully known. */
    private static BoundingBox areaAround(Double lat, Double lng) {
        if (lat == null || lng == null) return null;
        return BoundingBox.around(lat, lng, FILTER_DISTANCE_SORT_BBOX_KM);
    }

    public Property incrementViewCount(Long id) {
        Property property = getPropertyById(id);
        property.setViewCount(property.getViewCount() + 1);
        return populateRatings(propertyRepository.save(property));
    }

    public Property confirmAvailability(Long id) {
        Property property = getPropertyById(id);
        // An old reminder must not relist a property taken down since.
        if (!property.isAvailable() && property.getRemindedAt() == null) {
            throw ApiException.conflict("This reminder is out of date. "
                    + "To list the property again, use your dashboard.");
        }
        property.setAvailable(true);
        property.setLastConfirmedAt(LocalDateTime.now());
        property.setRemindedAt(null);
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "All set",
                    "Thanks for confirming — " + listingName(saved) + " is showing as available and tenants can find it in search.",
                    Map.of("type", NotificationType.AVAILABILITY_CONFIRMED.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return populateRatings(saved);
    }

    public void saveProperty(User user, Long propertyId) {
        Property property = getPropertyById(propertyId);
        if (!user.getSavedPropertyIds().contains(propertyId)) {
            user.getSavedPropertyIds().add(propertyId);
            property.setSaveCount(property.getSaveCount() + 1);
            userRepository.save(user);
            propertyRepository.save(property);
        }
    }

    public void unsaveProperty(User user, Long propertyId) {
        Property property = getPropertyById(propertyId);
        if (user.getSavedPropertyIds().contains(propertyId)) {
            user.getSavedPropertyIds().remove(propertyId);
            property.setSaveCount(Math.max(0, property.getSaveCount() - 1));
            userRepository.save(user);
            propertyRepository.save(property);
        }
    }

    public List<Property> getSavedProperties(User user) {
        if (user.getSavedPropertyIds() == null || user.getSavedPropertyIds().isEmpty()) {
            return Collections.emptyList();
        }
        return populateRatings(propertyRepository.findByIdIn(user.getSavedPropertyIds()));
    }

    public void deleteProperty(Long id) {
        Property property = getPropertyById(id);
        // A signed move-in inspection and an authority claim are records other
        // people rely on, so a listing that has one is taken off the market
        // (marked rented) rather than erased.
        if (moveInInspectionRepository.existsByProperty(property)
                || authorityClaimRepository.existsByPropertyId(property.getId())) {
            throw ApiException.conflict(
                    "This listing has move-in inspection or ownership records attached, so it can't be deleted. "
                            + "Mark it as rented to take it off the market.");
        }
        fileDeletionQueue.queueListingFiles(property);
        // Copied first: the listing's collections go with the listing.
        List<String> documents = property.getDocumentUrls() == null
                ? List.of() : new ArrayList<>(property.getDocumentUrls());
        reviewRepository.deleteByProperty(property);
        propertyReportRepository.deleteByProperty(property);
        communityCheckRepository.deleteByProperty(property);
        applicationRepository.deleteByProperty(property);
        propertyRepository.delete(property);
        retirePrivateDocuments(documents);
    }

    /**
     * Removes the private ownership documents a deleted listing referred to,
     * unless another listing still refers to them. The record stays, marked
     * deleted, because the audit trail points at it; the file is queued for
     * deletion after the retention period. Identity documents and documents
     * belonging to an authority claim are not the listing's to remove.
     *
     * @param entries the deleted listing's document entries
     */
    private void retirePrivateDocuments(List<String> entries) {
        for (String entry : entries) {
            Long id = MediaUrlPolicy.privateDocumentId(entry);
            if (id == null || propertyRepository.isMediaUrlInUse(entry)) {
                continue;
            }
            verificationDocumentRepository.findById(id)
                    .filter(d -> d.getDeletedAt() == null && d.getClaim() == null
                            && d.getDocType() != null && !d.getDocType().isIdentity())
                    .ifPresent(d -> {
                        fileDeletionQueue.queuePrivateKey(d.getStorageKey());
                        d.setAiOpinion(null);
                        d.setDeletedAt(LocalDateTime.now());
                        verificationDocumentRepository.save(d);
                    });
        }
    }

    /**
     * Flips availability only -- deliberately avoids touching any other
     * field. See PropertyController.setAvailability for why: updateProperty
     * above does a full overwrite, which is only safe when the caller has
     * the complete, current object (e.g. the edit-listing flow), not for
     * a simple toggle from a listings dashboard.
     */
    public Property setAvailability(Long id, boolean available) {
        Property existing = getPropertyById(id);
        existing.setAvailable(available);
        existing.setLastConfirmedAt(LocalDateTime.now());
        existing.setRemindedAt(null);
        Property saved = propertyRepository.save(existing);
        if (!available && saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Listing marked as rented",
                    "Nice one — " + listingName(saved) + " is now marked as rented and hidden from search. Whenever you have another vacancy, you can reactivate it anytime.",
                    Map.of("type", NotificationType.LISTING_MARKED_RENTED.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return populateRatings(saved);
    }

    public Property updateProperty(Long id, Property updated) {
        Property existing = getPropertyById(id);
        // Before the overwrite below, so an over-limit edit changes nothing.
        assertWithinLimits(updated);
        // Read before the full overwrite below: deciding whether the address
        // changed needs the old text, and it is replaced a few lines down.
        String previousAddress = existing.getLocation();
        Set<String> previousPhotos = photoUrls(existing);
        existing.setTitle(updated.getTitle());
        existing.setBuildingName(updated.getBuildingName());
        existing.setLocation(updated.getLocation());
        existing.setPrice(updated.getPrice());
        existing.setBedrooms(updated.getBedrooms());
        existing.setType(updated.getType());
        // Only a listing that was off the market and stays off keeps its
        // reminder, which is what still lets its owner confirm it. Any other
        // edit answers or voids it.
        if (existing.isAvailable() || updated.isAvailable()) {
            existing.setRemindedAt(null);
        }
        existing.setAvailable(updated.isAvailable());
        existing.setLandlordPhone(updated.getLandlordPhone());
        existing.setLandlordName(updated.getLandlordName());
        existing.setDescription(updated.getDescription());
        existing.setImageUrl(updated.getImageUrl());
        // GPS verification proves the owner was physically at a specific
        // pinned coordinate -- if that coordinate moves meaningfully,
        // the old verification no longer says anything true about the
        // new one, so it must be cleared and re-earned. Checked against
        // the *existing* lat/lng before they're overwritten below.
        // The address text is the other half of what verification vouched
        // for (the pin was checked against it), so changing either one means
        // it has to be re-earned.
        if (pinMoved(
                existing.getLatitude(), existing.getLongitude(),
                updated.getLatitude(), updated.getLongitude())
                || addressTextChanged(previousAddress, updated.getLocation())) {
            existing.setGpsVerified(false);
            existing.setGpsVerifiedAt(null);
        }
        // An endorsement vouches for one owner number and one place.
        if ((updated.getOwnerVerifyPhone() != null
                && !java.util.Objects.equals(
                        PhoneNumbers.e164(existing.getOwnerVerifyPhone()),
                        PhoneNumbers.e164(updated.getOwnerVerifyPhone())))
                || pinMoved(
                        existing.getLatitude(), existing.getLongitude(),
                        updated.getLatitude(), updated.getLongitude())
                || addressTextChanged(previousAddress, updated.getLocation())) {
            existing.setLandlordEndorsed(false);
        }
        existing.setLatitude(updated.getLatitude());
        existing.setLongitude(updated.getLongitude());
        existing.setHouseType(updated.getHouseType());
        existing.setBathrooms(updated.getBathrooms());
        existing.setFurnished(updated.isFurnished());
        existing.setParking(updated.isParking());
        existing.setWater(updated.isWater());
        existing.setWifi(updated.isWifi());
        existing.setSecurity(updated.isSecurity());
        existing.setPetFriendly(updated.isPetFriendly());
        existing.setBalcony(updated.isBalcony());
        existing.setAc(updated.isAc());
        existing.setHeating(updated.isHeating());
        existing.setLaundry(updated.isLaundry());
        existing.setDstv(updated.isDstv());
        existing.setFence(updated.isFence());
        existing.setIntercom(updated.isIntercom());
        existing.setElevator(updated.isElevator());
        existing.setCaretaker(updated.isCaretaker());
        existing.setRooftop(updated.isRooftop());
        existing.setGarden(updated.isGarden());
        existing.setStorage(updated.isStorage());
        existing.setPool(updated.isPool());
        existing.setGym(updated.isGym());
        existing.setPlayArea(updated.isPlayArea());
        existing.setCleaning(updated.isCleaning());
        existing.setGarbage(updated.isGarbage());
        existing.setWheelchair(updated.isWheelchair());
        existing.setSolar(updated.isSolar());
        existing.setGenerator(updated.isGenerator());
        existing.setCustomAmenities(updated.getCustomAmenities());
        existing.setDeposit(updated.getDeposit());
        existing.setMoveInDate(updated.getMoveInDate());
        existing.setImageUrls(updated.getImageUrls());
        // An accepted document set vouches for those exact files. Once the
        // list changes, the new files have not been reviewed, so the
        // acceptance has to be earned again. Order and blank entries don't
        // count as a change.
        if (!documentSet(existing.getDocumentUrls()).equals(documentSet(updated.getDocumentUrls()))) {
            existing.setDocumentVerified(false);
        }
        existing.setDocumentUrls(updated.getDocumentUrls());
        // documentVerified, landlordEndorsed, and endorsementToken are
        // admin/system-controlled trust badges -- never copy from the
        // request body. They change only through their dedicated flows
        // (admin doc verify, public endorsement endpoint, etc.).
        existing.setVideoUrl(updated.getVideoUrl());
        if (updated.getCountry() != null) existing.setCountry(updated.getCountry());
        
        // Landlord, Caretaker, Utility fields (endorsement fields excluded)
        existing.setDirectLandlord(updated.isDirectLandlord());
        if (updated.getOwnerVerifyName() != null) existing.setOwnerVerifyName(updated.getOwnerVerifyName());
        if (updated.getOwnerVerifyPhone() != null) existing.setOwnerVerifyPhone(updated.getOwnerVerifyPhone());
        if (updated.getManagerRole() != null) existing.setManagerRole(updated.getManagerRole());
        if (updated.getCaretakerName() != null) existing.setCaretakerName(updated.getCaretakerName());
        if (updated.getCaretakerPhone() != null) existing.setCaretakerPhone(updated.getCaretakerPhone());
        existing.setCaretakerLivesOnSite(updated.isCaretakerLivesOnSite());
        existing.setDepositMonths(updated.getDepositMonths());
        existing.setWaterFee(updated.getWaterFee());
        existing.setGarbageFee(updated.getGarbageFee());
        existing.setServiceCharge(updated.getServiceCharge());
        if (updated.getElectricityType() != null) existing.setElectricityType(updated.getElectricityType());
        if (updated.getNearbyFacilities() != null) existing.setNearbyFacilities(updated.getNearbyFacilities());

        // A listing placed UNDER_REVIEW by reports or admin moderation
        // cannot have its status changed by the landlord -- only an
        // admin action (restoreListing / hideListing) can move it out.
        if ("UNDER_REVIEW".equals(existing.getStatus()) && updated.getStatus() != null
                && !"UNDER_REVIEW".equals(updated.getStatus())) {
            throw ApiException.forbidden(
                    "This listing is under admin review and its status cannot be changed.");
        }
        // Reject arbitrary or system-only status values. Without this a
        // landlord could inject "HACKED" or self-assign "UNDER_REVIEW".
        if (updated.getStatus() != null
                && !LANDLORD_ALLOWED_STATUSES.contains(updated.getStatus())) {
            throw ApiException.badRequest(
                    "Invalid status '" + updated.getStatus()
                    + "'. Allowed values: " + LANDLORD_ALLOWED_STATUSES);
        }
        // A full-overwrite save must never take a live listing off the
        // market: the wizard's autosave used to send DRAFT for listings
        // being edited, silently unpublishing them. Withdrawing a listing
        // has to be a deliberate lifecycle action, not a side effect of
        // saving field edits.
        if ("PUBLISHED".equals(existing.getStatus()) && "DRAFT".equals(updated.getStatus())) {
            throw ApiException.conflict(
                    "A published listing can't be moved back to draft by saving changes.");
        }
        boolean wasLive = "PUBLISHED".equals(existing.getStatus());
        if (updated.getStatus() != null) {
            existing.setStatus(updated.getStatus());
        }
        // Checked on the listing as it will be saved, and on every save that
        // leaves it public -- not just on the DRAFT -> PUBLISHED transition --
        // so editing a live listing can't blank out a required field. The
        // transaction rolls back on failure, so nothing above is persisted.
        if ("PUBLISHED".equals(existing.getStatus())) {
            assertPublishable(existing);
            if (!wasLive) {
                openForTenants(existing);
            }
        }
        existing.setLastConfirmedAt(LocalDateTime.now());
        recomputeVerification(existing);
        propertyRiskService.recompute(existing);
        Property result = populateRatings(propertyRepository.save(existing));
        publishPhotosAdded(existing, previousPhotos);
        return result;
    }

    public Property getByEndorsementToken(String token) {
        return propertyRepository.findByEndorsementToken(token)
                .orElseThrow(() -> ApiException.notFound("Listing not found with endorsement token: " + token));
    }

    /**
     * Records the property owner's approval. The link alone proves nothing,
     * because the lister holds it too: the caller must also present a Firebase
     * ID token for the owner phone recorded on the listing, obtained by SMS
     * code. That number must not be the lister's own. Approval happens once.
     */
    public Property endorseListing(String token, String verifierName, String idToken) {
        Property property = getByEndorsementToken(token);
        if (property.isLandlordEndorsed()) {
            throw ApiException.conflict("This listing has already been endorsed.");
        }
        String ownerPhone = PhoneNumbers.e164(property.getOwnerVerifyPhone());
        if (ownerPhone == null) {
            throw ApiException.badRequest("This listing has no valid owner phone number.");
        }
        User lister = property.getOwner();
        if (lister == null || !lister.isPhoneVerified()) {
            throw ApiException.forbidden("The lister must verify their own phone number first.");
        }
        if (ownerPhone.equals(PhoneNumbers.e164(lister.getPhone()))
                || ownerPhone.equals(PhoneNumbers.e164(property.getCaretakerPhone()))) {
            throw ApiException.forbidden("The owner's number must differ from the lister's.");
        }
        String provenPhone = PhoneNumbers.e164(firebasePhoneAuthService.verifyPhoneToken(idToken));
        if (!ownerPhone.equals(provenPhone)) {
            throw ApiException.forbidden("Verify the owner's phone number by SMS to endorse this listing.");
        }
        property.setLandlordEndorsed(true);
        property.setOwnerVerifyName(verifierName);
        property.setOwnerVerifyPhone(ownerPhone);
        recomputeVerification(property);
        return populateRatings(propertyRepository.save(property));
    }

    /**
     * True if [newLat]/[newLng] is a different location from
     * [oldLat]/[oldLng] -- either one side is missing where the other
     * isn't (conservatively treated as a change, since there's nothing to
     * compare), or the two points are further apart than
     * {@link #PIN_MOVE_TOLERANCE_METERS}. A verification only vouches for
     * the pin it was earned at, so moving the pin has to clear it.
     */
    private boolean pinMoved(Double oldLat, Double oldLng, Double newLat, Double newLng) {
        boolean hadOld = oldLat != null && oldLng != null;
        boolean hasNew = newLat != null && newLng != null;
        if (hadOld != hasNew) return true;
        if (!hadOld) return false; // neither had coordinates -- nothing changed
        return GeoUtils.haversineMeters(oldLat, oldLng, newLat, newLng) > PIN_MOVE_TOLERANCE_METERS;
    }

    /** True when the address text really changed; case and spacing don't count. */
    /** The non-blank document links as a set, so comparing two lists ignores
     *  order and empty entries. A null list is the same as an empty one. */
    private static Set<String> documentSet(List<String> urls) {
        if (urls == null) {
            return Set.of();
        }
        return urls.stream()
                .filter(url -> url != null && !url.isBlank())
                .collect(Collectors.toSet());
    }

    private static boolean addressTextChanged(String oldText, String newText) {
        return !normaliseAddress(oldText).equals(normaliseAddress(newText));
    }

    private static String normaliseAddress(String text) {
        return text == null ? "" : text.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    /**
     * Dedicated one-tap publish action for a draft, used by the
     * landlord dashboard's quick-publish button so flipping a draft
     * live doesn't require reopening the whole listing wizard. Still
     * runs the same {@link PublicationPolicy} as every other path to
     * PUBLISHED.
     */
    public Property publishDraft(Long id) {
        Property existing = getPropertyById(id);
        if ("UNDER_REVIEW".equals(existing.getStatus())) {
            throw ApiException.forbidden(
                    "This listing is under admin review and cannot be published.");
        }
        assertPublishable(existing);
        boolean wasLive = "PUBLISHED".equals(existing.getStatus());
        existing.setStatus("PUBLISHED");
        if (!wasLive) {
            openForTenants(existing);
        }
        if (existing.getListedAt() == null) {
            existing.setListedAt(LocalDateTime.now());
        }
        existing.setLastConfirmedAt(LocalDateTime.now());
        recomputeVerification(existing);
        return populateRatings(propertyRepository.save(existing));
    }

    /**
     * Makes a listing that is going live findable. Feeds and search only show
     * listings that are available, and a draft left idle can have been marked
     * unavailable (or carry a pending availability reminder) from before it
     * was ever published, so going live has to reset both. A listing that is
     * already live is never passed here: a landlord's "rented" toggle on a
     * published listing must survive a re-publish.
     */
    private static void openForTenants(Property property) {
        property.setAvailable(true);
        property.setRemindedAt(null);
    }

    /** Null-safe listing name for push notification bodies. */
    private static String listingName(Property p) {
        return (p.getTitle() != null && !p.getTitle().isBlank()) ? p.getTitle() : "Your listing";
    }

    /** Admin marks a listing's photos as reviewed and genuine. */
    public Property approvePhotos(Long id) {
        Property property = getPropertyById(id);
        property.setPhotoApproved(true);
        recomputeVerification(property);
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Your photos look great",
                    "We've reviewed the photos for " + listingName(saved) + " and everything checks out. Your listing is now showing the verified badge — tenants love seeing that.",
                    Map.of("type", NotificationType.PHOTO_APPROVED.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /** Admin rejects a listing's photos as fake/stock/unusable. Kept
     *  symmetric with approvePhotos: same lookup, same save, same
     *  push-notification pattern, just the opposite verdict -- plus a
     *  reason so the owner knows what to fix. */
    public Property rejectPhotos(Long id, String reason) {
        Property property = getPropertyById(id);
        property.setPhotoApproved(false);
        property.setPhotoRejected(true);
        property.setPhotoRejectionReason(reason);
        property.setPhotoRejectedAt(LocalDateTime.now());
        recomputeVerification(property);
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            String detail = (reason != null && !reason.isBlank())
                    ? reason
                    : "they didn't quite meet our quality standards";
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Quick update on your photos",
                    "We took a look at the photos for " + listingName(saved) + " and unfortunately couldn't approve them — " + detail + ". Upload new ones and we'll get them reviewed right away.",
                    Map.of("type", NotificationType.PHOTO_REJECTED.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /** Listings awaiting photo review -- have GPS + a confirmed phone
     *  already, just missing the admin sign-off. Excludes listings
     *  already rejected so they don't loop back into the queue until
     *  the owner re-uploads photos (see PropertyService.rejectPhotos). */
    public List<Property> getPendingPhotoReview() {
        return propertyRepository.findByPhotoApprovedFalseAndPhotoRejectedFalse();
    }

    /** Listings with submitted documents that no admin has accepted yet,
     *  oldest first. Independent of the photo queue: a listing whose photos
     *  were approved long ago still appears here until its documents are
     *  reviewed. */
    public List<Property> getPendingDocumentReview() {
        return propertyRepository.findPendingDocumentReview();
    }

    /** Admin accepts a listing's documents as genuine. Idempotent. Refuses a
     *  listing with nothing submitted, since accepting nothing would mark a
     *  listing as document-verified that has no documents. */
    public Property acceptDocuments(Long id) {
        Property property = getPropertyById(id);
        boolean hasDocuments = property.getDocumentUrls() != null
                && property.getDocumentUrls().stream().anyMatch(url -> url != null && !url.isBlank());
        if (!hasDocuments) {
            throw ApiException.badRequest("This listing has no documents to accept.");
        }
        property.setDocumentVerified(true);
        recomputeVerification(property);
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Documents all good",
                    "We've gone through the documents for " + listingName(saved) + " and verified everything. Your listing now carries the document-verified badge, which helps build trust with potential tenants.",
                    Map.of("type", NotificationType.DOCUMENTS_APPROVED.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /**
     * Records a report against a listing. One report per user per
     * listing -- repeat reports from the same person don't count twice
     * toward the auto-hide threshold, since that would let one person
     * hide a listing alone by spamming the button. Once REPORT_THRESHOLD
     * distinct users have reported it, the listing flips to UNDER_REVIEW
     * and disappears from public feed/search/detail immediately -- the
     * same status field and query filters built for drafts, reused here
     * rather than adding a second hidden-listing mechanism.
     */
    @Transactional
    public PropertyReport reportProperty(Long propertyId, User reporter, String reason, String details) {
        Property property = getPropertyById(propertyId);

        if (property.getOwner() != null && property.getOwner().getId().equals(reporter.getId())) {
            throw ApiException.badRequest("You cannot report your own listing.");
        }

        if (propertyReportRepository.existsByPropertyAndReportedBy(property, reporter)) {
            throw ApiException.badRequest("You've already reported this listing.");
        }

        PropertyReport report = new PropertyReport();
        report.setProperty(property);
        report.setReportedBy(reporter);
        report.setReason(reason);
        report.setDetails(details);

        try {
            propertyReportRepository.saveAndFlush(report);
        } catch (DataIntegrityViolationException e) {
            throw ApiException.badRequest("You've already reported this listing.");
        }

        long totalReports = propertyReportRepository.countByProperty(property);
        propertyRiskService.recompute(property);

        boolean crossedThreshold = totalReports >= REPORT_THRESHOLD && "PUBLISHED".equals(property.getStatus());
        if (crossedThreshold) {
            property.setStatus("UNDER_REVIEW");
            log.warn("Property ID {} status updated to UNDER_REVIEW due to reaching report threshold ({})", propertyId, totalReports);
        }
        propertyRepository.save(property);

        if (crossedThreshold && property.getOwner() != null) {
            // Deliberately doesn't name the reporter or reason here --
            // that detail is for the admin review queue, not the
            // landlord, both to protect reporter anonymity and because
            // the reports haven't been judged yet.
            firebasePushService.sendToUser(
                    property.getOwner(),
                    "Heads up about your listing",
                    "We've temporarily paused " + listingName(property) + " while we look into some feedback we received. This is just a routine check — we'll follow up once the review is done.",
                    Map.of("type", NotificationType.LISTING_UNDER_REVIEW.key(), "propertyId", String.valueOf(property.getId()))
            );
        }

        log.info("User ID {} reported property ID {} with reason: {}", reporter.getId(), propertyId, reason);
        return report;
    }

    /**
     * Listings with report activity an admin hasn't reviewed yet --
     * deliberately every property with at least one unreviewed report,
     * not just ones that crossed REPORT_THRESHOLD and got auto-hidden.
     * A single report is real signal worth a human look even if it's
     * not enough on its own to pull the listing from public view.
     * Sorted by report count so the most-flagged listings surface first.
     */
    public List<Property> getFlaggedForReview() {
        List<Property> flagged = propertyReportRepository.findPropertiesWithUnreviewedReports();
        if (flagged.isEmpty()) {
            return flagged;
        }
        // One grouped query for every flagged listing's total report count,
        // rather than a countByProperty call per listing.
        List<Long> ids = flagged.stream().map(Property::getId).toList();
        Map<Long, Long> countsById = propertyReportRepository.countReportsByPropertyIds(ids).stream()
                .collect(Collectors.toMap(
                        PropertyReportRepository.PropertyReportCount::getPropertyId,
                        PropertyReportRepository.PropertyReportCount::getReportCount));
        for (Property property : flagged) {
            property.setReportCount(countsById.getOrDefault(property.getId(), 0L));
        }
        flagged.sort((a, b) -> Long.compare(b.getReportCount(), a.getReportCount()));
        return flagged;
    }

    public List<PropertyReport> getReportsForProperty(Long propertyId) {
        Property property = getPropertyById(propertyId);
        return propertyReportRepository.findByPropertyOrderByCreatedAtDesc(property);
    }

    /**
     * Admin manually pulls a listing from public view over reports that
     * haven't crossed REPORT_THRESHOLD -- for cases where even one or two
     * reports are clearly legitimate and don't need three people to
     * notice before acting. Marks the reports reviewed in the same
     * action, since hiding the listing IS the review decision.
     */
    public Property hideListing(Long propertyId) {
        Property property = getPropertyById(propertyId);
        property.setStatus("UNDER_REVIEW");
        property.setReportsReviewedAt(LocalDateTime.now());
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Heads up about your listing",
                    "We've temporarily paused " + listingName(saved) + " while we look into some feedback we received. This is just a routine check — we'll follow up once the review is done.",
                    Map.of("type", NotificationType.LISTING_UNDER_REVIEW.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /**
     * Admin looked at the reports and decided no action is needed --
     * the listing stays exactly as it is (published or otherwise), but
     * the reports are marked reviewed so they stop showing up as
     * unreviewed in the queue. A fresh report after this still
     * reintroduces the listing to the queue.
     */
    public Property dismissReports(Long propertyId) {
        Property property = getPropertyById(propertyId);
        property.setReportsReviewedAt(LocalDateTime.now());
        return propertyRepository.save(property);
    }

    /**
     * A reviewed listing that no longer meets the publication rules can't go
     * straight back live. It goes back to DRAFT instead, where its owner can
     * edit it (UNDER_REVIEW doesn't allow that, so blocking the restore
     * outright would leave it stuck), and the owner is told what to fix.
     */
    private Property returnToDraftWithReasons(Property property, List<PublicationViolation> violations) {
        property.setStatus("DRAFT");
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            String name = listingName(saved);
            String reasons = violations.stream()
                    .map(PublicationViolation::message)
                    .collect(Collectors.joining(". "));
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Almost there",
                    "Good news — " + name + " passed our review. There's just a small thing to update before it goes live: " + reasons + ". Once you've made the change, it'll publish automatically.",
                    Map.of("type", NotificationType.LISTING_NEEDS_CHANGES.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /**
     * Admin decision after reviewing a flagged listing: either restore
     * it to public view (reports were unfounded) or leave it hidden.
     * Doesn't delete anything either way -- a genuinely bad listing
     * still gets removed through the existing delete endpoint, which
     * is a separate, more deliberate action than a review decision.
     * Either branch marks the reports reviewed, since this is itself
     * the review decision. A listing that is restored but no longer meets
     * the publication rules goes back to DRAFT rather than live.
     */
    public Property resolveReportedListing(Long propertyId, boolean restore) {
        Property property = getPropertyById(propertyId);
        property.setReportsReviewedAt(LocalDateTime.now());
        if (restore) {
            // Restoring is one more way to make a listing public, so it meets
            // the same publication rules as every other route.
            List<PublicationViolation> violations = PublicationPolicy.validate(property);
            if (!violations.isEmpty()) {
                return returnToDraftWithReasons(property, violations);
            }
            property.setStatus("PUBLISHED");
            Property saved = propertyRepository.save(property);
            if (saved.getOwner() != null) {
                firebasePushService.sendToUser(
                        saved.getOwner(),
                        "Your listing is back up",
                        "We looked into the reports on " + listingName(saved) + " and everything is fine — your listing is live again and in good standing.",
                        Map.of("type", NotificationType.LISTING_RESTORED.key(), "propertyId", String.valueOf(saved.getId()))
                );
            }
            return saved;
        }
        // Admin decided to keep the listing hidden — notify the owner.
        Property saved = propertyRepository.save(property);
        if (saved.getOwner() != null) {
            firebasePushService.sendToUser(
                    saved.getOwner(),
                    "Update on your listing",
                    "After reviewing " + listingName(saved) + ", we've decided to keep it paused for now. If you think something's off, feel free to reach out to our support team — we're here to help.",
                    Map.of("type", NotificationType.LISTING_KEPT_HIDDEN.key(), "propertyId", String.valueOf(saved.getId()))
            );
        }
        return saved;
    }

    /**
     * Whether this user is currently eligible to submit a community
     * accuracy check for this listing -- gated on having applied to it,
     * the closest concrete signal of genuine engagement Roost has today
     * (no scheduled-viewing tracking exists yet). Exposed separately
     * from submitCommunityCheck so the app can decide whether to show
     * the prompt at all before the user tries to submit one.
     */
    public boolean canSubmitCommunityCheck(Long propertyId, User respondent) {
        Property property = getPropertyById(propertyId);
        boolean hasApplied = applicationRepository.existsByPropertyAndApplicant(property, respondent);
        boolean alreadySubmitted = communityCheckRepository.existsByPropertyAndRespondent(property, respondent);
        return hasApplied && !alreadySubmitted;
    }

    /**
     * Records a tenant's post-application accuracy confirmation. One
     * per tenant per listing -- repeat submissions don't inflate the
     * Community Verified count. Once COMMUNITY_VERIFIED_THRESHOLD
     * distinct tenants confirm the listing was fully accurate (visited,
     * photos/location/price all matched), the badge flips on. It never
     * flips back off from a single later negative response -- that's a
     * deliberate choice for now: a badge that flickers on and off as
     * responses trickle in would be a confusing signal, and reversing
     * community trust earned over multiple confirmations based on one
     * dissenting report is closer to what the report/threshold system
     * already exists to handle.
     */
    public CommunityCheck submitCommunityCheck(Long propertyId, User respondent, boolean visited,
                                                boolean photosAccurate, boolean locationAccurate,
                                                boolean priceAccurate, boolean wouldRecommend) {
        Property property = getPropertyById(propertyId);

        if (!applicationRepository.existsByPropertyAndApplicant(property, respondent)) {
            throw ApiException.badRequest("Only tenants who applied to this listing can confirm its accuracy.");
        }
        if (communityCheckRepository.existsByPropertyAndRespondent(property, respondent)) {
            throw ApiException.badRequest("You've already submitted a confirmation for this listing.");
        }

        CommunityCheck check = new CommunityCheck();
        check.setProperty(property);
        check.setRespondent(respondent);
        check.setVisited(visited);
        check.setPhotosAccurate(photosAccurate);
        check.setLocationAccurate(locationAccurate);
        check.setPriceAccurate(priceAccurate);
        check.setWouldRecommend(wouldRecommend);
        communityCheckRepository.save(check);

        propertyRiskService.recompute(property);

        if (!property.isCommunityVerified()) {
            long accurateCount = communityCheckRepository.countFullyAccurateConfirmations(property);
            if (accurateCount >= COMMUNITY_VERIFIED_THRESHOLD) {
                property.setCommunityVerified(true);
            }
        }
        propertyRepository.save(property);

        return check;
    }

    /**
     * Fetches a property without rating population -- used internally by
     * other methods in this class (incrementViewCount, updateProperty, etc.)
     * that are about to mutate and re-save it anyway, where populating
     * ratings on the intermediate read would just be wasted work, and by
     * other services (ApplicationService, ReviewService) and ownership
     * checks that only need the entity itself, not its rating display data.
     */
    public Property getPropertyById(Long id) {
        return propertyRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound("Property not found with id: " + id));
    }

    /** Same lookup as {@link #getPropertyById}, but with ratings populated -- for the property detail view specifically. */
    public Property getPropertyDetail(Long id) {
        return populateRatings(getPropertyById(id));
    }

    private static final int MAX_SIMILAR = 8;
    private static final double SIMILAR_RADIUS_KM = 3.0;

    /**
     * "Similar listings" for the property detail page -- same house
     * type and bedroom count, near this listing, excluding itself.
     * Uses the same comparable-listings definition as the fair-price
     * line and the market estimate (same country, recently confirmed;
     * see {@link ComparableListingFinder}), so a tenant is never shown
     * as "similar" a listing the price comparison ignored. Nearest
     * first; falls back to the same location text when fewer than three
     * are found nearby.
     */
    public List<Property> getSimilarProperties(Long id) {
        return comparableListingFinder.find(getPropertyById(id), SIMILAR_RADIUS_KM, MAX_SIMILAR);
    }
}
