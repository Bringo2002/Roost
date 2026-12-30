package com.roost.controller;

import com.roost.dto.PropertyResponseDto;
import com.roost.dto.ReportRequestDto;
import com.roost.dto.ReportSubmissionResponseDto;
import com.roost.exception.ApiException;
import com.roost.model.MediaHash;
import com.roost.model.Property;
import com.roost.model.PropertyReport;
import com.roost.model.User;
import com.roost.model.Role;
import com.roost.repository.MediaHashRepository;
import com.roost.service.AdminListingService;
import com.roost.service.GpsReading;
import com.roost.service.MediaUploadPolicy;
import com.roost.service.MediaUrlPolicy;
import com.roost.service.PropertyService;
import com.roost.service.PropertySort;
import com.roost.service.PropertyRiskService;
import com.roost.service.RentEstimateService;
import com.roost.service.RateLimiterService;
import com.roost.service.R2StorageService;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.Locale;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.Map;
import java.util.logging.Logger;

@RestController
@RequestMapping("/api/properties")
public class PropertyController {

    private static final Logger log = Logger.getLogger(PropertyController.class.getName());

    private final PropertyService propertyService;
    private final PropertyRiskService propertyRiskService;
    private final RentEstimateService rentEstimateService;
    private final RateLimiterService rateLimiterService;
    private final AdminListingService adminListingService;

    @org.springframework.beans.factory.annotation.Autowired
    private R2StorageService r2StorageService;

    @org.springframework.beans.factory.annotation.Autowired
    private MediaHashRepository mediaHashRepository;

    /** Safety net for the legacy {@code /upload-photo} endpoint. New uploads
     *  use {@code /presign-upload} and bypass this server entirely — this cap
     *  only applies to the deprecated base64 path. */
    private static final int MAX_PHOTO_BYTES = 8 * 1024 * 1024; // 8 MB

    /** Raised from 60 MB to 500 MB for backward compat with any client still
     *  using the legacy {@code /upload-video} endpoint. Presigned uploads are
     *  capped at the same size by {@link MediaUploadPolicy}. */
    private static final long MAX_VIDEO_BYTES = MediaUploadPolicy.MAX_VIDEO_BYTES;

    public PropertyController(PropertyService propertyService, PropertyRiskService propertyRiskService,
                               RentEstimateService rentEstimateService, RateLimiterService rateLimiterService,
                               AdminListingService adminListingService) {
        this.propertyService = propertyService;
        this.propertyRiskService = propertyRiskService;
        this.rentEstimateService = rentEstimateService;
        this.rateLimiterService = rateLimiterService;
        this.adminListingService = adminListingService;
    }

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;

    /**
     * Turns the optional page/size query parameters into a Pageable: page
     * defaults to 0 and is never negative, size defaults to
     * {@link #DEFAULT_PAGE_SIZE} and is held between 1 and
     * {@link #MAX_PAGE_SIZE}, so a client can neither ask for a nonsense
     * page nor pull an unbounded one.
     */
    private static Pageable boundedPageable(Integer page, Integer size) {
        int cappedSize = Math.min(Math.max(size != null ? size : DEFAULT_PAGE_SIZE, 1), MAX_PAGE_SIZE);
        int safePage = page != null ? Math.max(page, 0) : 0;
        return PageRequest.of(safePage, cappedSize);
    }

    /**
     * Rejects a position that cannot be on Earth. Left alone, an out-of-range or NaN
     * coordinate builds a search area that matches nothing, and the caller quietly gets
     * an empty list. Either coordinate may be absent, which means "no position"; one that
     * is given must be a real latitude or longitude.
     */
    private static void requireValidPosition(Double lat, Double lng) {
        if (lat != null && !(Double.isFinite(lat) && lat >= -90 && lat <= 90)) {
            throw ApiException.badRequest("lat must be a number between -90 and 90");
        }
        if (lng != null && !(Double.isFinite(lng) && lng >= -180 && lng <= 180)) {
            throw ApiException.badRequest("lng must be a number between -180 and 180");
        }
    }

    @GetMapping
    public List<PropertyResponseDto> getAllProperties(
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            // Optional ordering. Absent keeps nearest-first (with lat/lng) or newest-first.
            // The only value accepted is the legacy "for_you", which app versions from
            // before the For You tab was removed still send. It is served as the plain
            // feed, so those installs keep working. Drop it once no installed version sends it.
            @RequestParam(required = false) String sort,
            // Optional two-letter code. Limits the feed to that country.
            @RequestParam(required = false) String country,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        requireValidPosition(lat, lng);
        if (sort != null && !sort.isBlank() && !"for_you".equalsIgnoreCase(sort.trim())) {
            throw ApiException.badRequest("Unknown sort '" + sort + "'. Expected: for_you");
        }
        // Always paginated: a bare request gets the first page of
        // DEFAULT_PAGE_SIZE, and size is capped at MAX_PAGE_SIZE.
        Pageable pageable = boundedPageable(page, size);
        if (country == null || country.isBlank()) {
            return PropertyResponseDto.from(propertyService.getAllProperties(lat, lng, pageable));
        }
        String code = country.trim();
        if (!code.matches("[A-Za-z]{2}")) {
            throw ApiException.badRequest("Unknown country '" + country + "'. Expected a two-letter code.");
        }
        return PropertyResponseDto.from(propertyService.getAllPropertiesInCountry(
                code.toUpperCase(Locale.ROOT), lat, lng, pageable));
    }

    @GetMapping("/nearby")
    public List<PropertyResponseDto> getNearby(
            @RequestParam double lat,
            @RequestParam double lng,
            @RequestParam(defaultValue = "10") double radius,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        requireValidPosition(lat, lng);
        // Paginated by default (like every other list endpoint here): a wide
        // radius would otherwise return every PUBLISHED listing in range in
        // a single response.
        return PropertyResponseDto.from(propertyService.getNearby(lat, lng, radius, boundedPageable(page, size)));
    }

    /**
     * Public host-profile listings: PUBLISHED-only, scoped to one owner,
     * paginated by default.
     */
    @GetMapping("/by-owner/{ownerId}")
    public List<PropertyResponseDto> getPublishedPropertiesByOwner(
            @PathVariable Long ownerId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        Pageable pageable = boundedPageable(page, size);
        return PropertyResponseDto.from(propertyService.getPublishedPropertiesByOwner(ownerId, pageable));
    }

    @GetMapping("/filter")
    public List<PropertyResponseDto> filterProperties(
            @RequestParam(required = false) String type,
            @RequestParam(required = false) Double minPrice,
            @RequestParam(required = false) Double maxPrice,
            @RequestParam(required = false) Integer bedrooms,
            @RequestParam(required = false) Boolean furnished,
            @RequestParam(required = false) Boolean parking,
            @RequestParam(required = false) Boolean wifi,
            @RequestParam(required = false) Boolean water,
            @RequestParam(required = false) Boolean security,
            @RequestParam(required = false) Boolean verified,
            // Free-text remainder of the user's search box -- see
            // PropertyService#filter and PropertyRepository for how
            // this is matched.
            @RequestParam(required = false) String q,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            // Optional ordering: recommended, newest, price_asc or price_desc (see
            // PropertySort). Absent keeps the existing behaviour: nearest first when
            // lat/lng are sent, otherwise newest first. With an explicit order, lat/lng
            // only bound the area that is searched; they never affect the order.
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size) {
        requireValidPosition(lat, lng);
        PropertySort order = null;
        if (sort != null && !sort.isBlank()) {
            order = PropertySort.fromParam(sort).orElseThrow(() ->
                    ApiException.badRequest("Unknown sort '" + sort + "'. Expected: " + PropertySort.ACCEPTED));
        }
        // Always paginated: a bare request gets the first page of
        // DEFAULT_PAGE_SIZE, and size is capped at MAX_PAGE_SIZE.
        Pageable pageable = boundedPageable(page, size);
        if (order == PropertySort.RECOMMENDED) {
            return PropertyResponseDto.from(propertyService.filterRecommended(type, minPrice, maxPrice, bedrooms, furnished, parking, wifi, water, security, verified, q, lat, lng, pageable));
        }
        if (order != null) {
            return PropertyResponseDto.from(propertyService.filterOrdered(type, minPrice, maxPrice, bedrooms, furnished, parking, wifi, water, security, verified, q, lat, lng, order, pageable));
        }
        return PropertyResponseDto.from(propertyService.filter(type, minPrice, maxPrice, bedrooms, furnished, parking, wifi, water, security, verified, q, lat, lng, pageable));
    }

    /** A viewer's repeat opens of the same listing inside this window count as one view. */
    private static final Duration VIEW_DEDUPE_WINDOW = Duration.ofMinutes(30);

    @GetMapping("/{id}/view")
    public ResponseEntity<PropertyResponseDto> incrementView(@PathVariable Long id,
                                                             @AuthenticationPrincipal User user,
                                                             HttpServletRequest httpRequest) {
        Property listing = propertyService.getPropertyDetail(id);
        requireVisibleTo(listing, user);

        // The owner opening their own listing, and a viewer's repeat opens,
        // still get the listing back; they just aren't counted as views.
        if (isOwnerOf(listing, user)) {
            return ResponseEntity.ok(PropertyResponseDto.forViewer(listing, null, user));
        }
        // Anonymous callers are told apart by IP (real IP behind the proxy, see RateLimitFilter).
        String viewer = user != null ? "user:" + user.getId() : "ip:" + httpRequest.getRemoteAddr();
        String viewKey = "view:" + id + ":" + viewer;
        if (rateLimiterService.isBlocked(viewKey, 1, VIEW_DEDUPE_WINDOW)) {
            return ResponseEntity.ok(PropertyResponseDto.forViewer(listing, null, user));
        }
        Property counted = propertyService.incrementViewCount(id);
        // Recorded only after the listing is known to exist, so unknown ids never add keys.
        rateLimiterService.record(viewKey);
        return ResponseEntity.ok(PropertyResponseDto.forViewer(counted, null, user));
    }

    private static boolean isOwnerOf(Property property, User viewer) {
        return viewer != null && property.getOwner() != null
                && property.getOwner().getId().equals(viewer.getId());
    }

    /**
     * Any non-PUBLISHED status (DRAFT, or UNDER_REVIEW after crossing the
     * report threshold) is only visible to its owner. A flagged or unfinished
     * listing must not be reachable by id from any public endpoint just
     * because it is hidden from search rather than deleted. Answers 404, not
     * 403, so the id doesn't confirm that a hidden listing exists.
     */
    private static void requireVisibleTo(Property property, User viewer) {
        if (!"PUBLISHED".equals(property.getStatus()) && !isOwnerOf(property, viewer)) {
            throw ApiException.notFound("Property not found");
        }
    }

    @PostMapping("/{id}/confirm")
    public ResponseEntity<?> confirmAvailability(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Property property = propertyService.getPropertyById(id);
        if (user.getRole() != Role.LANDLORD || property.getOwner() == null || !property.getOwner().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Only property owner can confirm availability."));
        }
        return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.confirmAvailability(id)));
    }

    /**
     * Called when the owner is physically at the property and taps
     * "Verify Location" -- takes the device's current GPS reading and
     * compares it against the listing's pinned coordinates server-side
     * (PropertyService.verifyGpsLocation), rather than trusting a
     * client-reported "yes I'm here."
     */
    @PostMapping("/{id}/verify-gps")
    public ResponseEntity<?> verifyGpsLocation(@PathVariable Long id,
                                                 @RequestBody Map<String, Double> body,
                                                 @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Property property = propertyService.getPropertyById(id);
        if (user.getRole() != Role.LANDLORD || property.getOwner() == null || !property.getOwner().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Only property owner can verify this location."));
        }
        Double lat = body.get("latitude");
        Double lng = body.get("longitude");
        if (lat == null || lng == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "latitude and longitude are required"));
        }
        // A missing accuracy or timestamp is passed on as "not reported" so
        // the policy rejects it through the same path as any other bad fix.
        Double accuracy = body.get("accuracyMeters");
        Double capturedAt = body.get("capturedAtEpochMs");
        GpsReading reading = new GpsReading(lat, lng,
                accuracy == null ? Double.NaN : accuracy,
                capturedAt == null ? 0L : capturedAt.longValue());

        // Only the owner reaches this point, so nobody else can use up the
        // owner's allowance by poking at their listing.
        String propertyKey = "verify-gps:property:" + id;
        String userKey = "verify-gps:user:" + user.getId();
        if (rateLimiterService.isBlocked(propertyKey, MAX_FAILED_GPS_PER_PROPERTY, GPS_ATTEMPT_WINDOW)
                || rateLimiterService.isBlocked(userKey, MAX_FAILED_GPS_PER_USER, GPS_ATTEMPT_WINDOW)) {
            auditGpsAttempt(id, user, "BLOCKED", reading, "too many failed attempts");
            throw ApiException.tooManyRequests(
                    "Too many location checks. Please wait a while before trying again.");
        }

        try {
            Property verified = propertyService.verifyGpsLocation(id, reading);
            // A pass clears this listing's failures. The user-wide count is
            // left to expire, so passing on one listing doesn't restore the
            // allowance for probing others.
            rateLimiterService.reset(propertyKey);
            auditGpsAttempt(id, user, "PASSED", reading, "");
            return ResponseEntity.ok(PropertyResponseDto.forOwner(verified));
        } catch (ApiException e) {
            if (e.getStatus() == HttpStatus.BAD_REQUEST) {
                rateLimiterService.record(propertyKey);
                rateLimiterService.record(userKey);
                auditGpsAttempt(id, user, "REJECTED", reading, e.getMessage());
            } else if (e.getStatus() == HttpStatus.SERVICE_UNAVAILABLE) {
                // The address service being down is not the owner's doing.
                auditGpsAttempt(id, user, "UNAVAILABLE", reading, e.getMessage());
            } else {
                auditGpsAttempt(id, user, "ERROR", reading, e.getMessage());
            }
            throw e;
        }
    }

    /** Failed location checks allowed per listing and per user in the window. */
    private static final int MAX_FAILED_GPS_PER_PROPERTY = 8;
    private static final int MAX_FAILED_GPS_PER_USER = 20;
    private static final Duration GPS_ATTEMPT_WINDOW = Duration.ofHours(1);

    /** One structured line per location-check attempt, so probing can be seen in the log. */
    private void auditGpsAttempt(Long propertyId, User user, String outcome, GpsReading reading, String reason) {
        String accuracy = Double.isNaN(reading.accuracyMeters()) ? "n/a" : String.valueOf(reading.accuracyMeters());
        // The reason can echo the address the lister typed; keep it on one line.
        String oneLine = reason == null ? "" : reason.replaceAll("[\\p{Cntrl}]", " ");
        log.info(String.format("GPS verify attempt property=%d user=%d outcome=%s accuracyMeters=%s reason=\"%s\"",
                propertyId, user.getId(), outcome, accuracy, oneLine));
    }

    @PostMapping("/{id}/report")
    public ResponseEntity<?> reportProperty(
            @PathVariable Long id,
            @Valid @RequestBody ReportRequestDto body,
            @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }

        String rateLimitKey = "report:user:" + user.getId();
        if (rateLimiterService.isBlocked(rateLimitKey, 5, Duration.ofHours(1))) {
            throw ApiException.badRequest("Too many reports submitted. Please wait before submitting another report.");
        }

        PropertyReport report = propertyService.reportProperty(id, user, body.getReason(), body.getDetails());
        rateLimiterService.record(rateLimitKey);

        return ResponseEntity.ok(ReportSubmissionResponseDto.from(report, "Report received. Our team will review this listing."));
    }

    /** Lets the app decide whether to show the "confirm accuracy" prompt
     *  at all, before the user tries to submit one. */
    @GetMapping("/{id}/community-check/eligible")
    public ResponseEntity<?> canSubmitCommunityCheck(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        boolean eligible = propertyService.canSubmitCommunityCheck(id, user);
        return ResponseEntity.ok(Map.of("eligible", eligible));
    }

    /**
     * Server-side market-price estimate -- see RentEstimateService for
     * why this replaced a client-side computation that fetched up to
     * 50 full property records per detail-page view. No auth required:
     * this is the same kind of market data anyone viewing the listing
     * already sees, not anything sensitive.
     */
    @GetMapping("/{id}/rent-estimate")
    public ResponseEntity<?> getRentEstimate(@PathVariable Long id, @AuthenticationPrincipal User user) {
        Property property = propertyService.getPropertyById(id);
        requireVisibleTo(property, user);
        RentEstimateService.RentEstimate estimate = rentEstimateService.estimate(property);
        if (estimate == null) {
            return ResponseEntity.ok(Map.of("available", false));
        }
        Map<String, Object> response = new java.util.LinkedHashMap<>();
        response.put("available", true);
        response.put("minPrice", estimate.minPrice());
        response.put("medianPrice", estimate.medianPrice());
        response.put("maxPrice", estimate.maxPrice());
        response.put("rating", estimate.rating());
        response.put("percentile", estimate.percentile());
        response.put("comparableCount", estimate.comparableCount());
        response.put("valueDrivers", estimate.valueDrivers());
        return ResponseEntity.ok(response);
    }

    /**
     * Listings similar to this one -- same house type and bedroom
     * count, nearby -- for the property detail page's "similar
     * listings" carousel. No auth required, same reasoning as
     * rent-estimate above: this is public browse data, not anything
     * tied to the viewer.
     */
    @GetMapping("/{id}/similar")
    public List<PropertyResponseDto> getSimilarProperties(@PathVariable Long id, @AuthenticationPrincipal User user) {
        requireVisibleTo(propertyService.getPropertyById(id), user);
        return PropertyResponseDto.from(propertyService.getSimilarProperties(id));
    }

    /**
     * A tenant's post-application confirmation of whether this listing
     * matched what was advertised -- gated server-side on having
     * actually applied to it (PropertyService.submitCommunityCheck),
     * not just on the client claiming eligibility.
     */
    @PostMapping("/{id}/community-check")
    public ResponseEntity<?> submitCommunityCheck(@PathVariable Long id,
                                                    @RequestBody Map<String, Boolean> body,
                                                    @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        boolean visited = Boolean.TRUE.equals(body.get("visited"));
        boolean photosAccurate = Boolean.TRUE.equals(body.get("photosAccurate"));
        boolean locationAccurate = Boolean.TRUE.equals(body.get("locationAccurate"));
        boolean priceAccurate = Boolean.TRUE.equals(body.get("priceAccurate"));
        boolean wouldRecommend = Boolean.TRUE.equals(body.get("wouldRecommend"));
        propertyService.submitCommunityCheck(id, user, visited, photosAccurate, locationAccurate, priceAccurate, wouldRecommend);
        return ResponseEntity.ok(Map.of("message", "Thanks for helping keep Roost accurate."));
    }

    @PostMapping("/{id}/save")
    public ResponseEntity<?> saveProperty(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        propertyService.saveProperty(user, id);
        return ResponseEntity.ok(Map.of("message", "Property saved to favorites"));
    }

    @DeleteMapping("/{id}/save")
    public ResponseEntity<?> unsaveProperty(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        propertyService.unsaveProperty(user, id);
        return ResponseEntity.ok(Map.of("message", "Property removed from favorites"));
    }

    @GetMapping("/saved")
    public ResponseEntity<?> getSavedProperties(@AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(PropertyResponseDto.from(propertyService.getSavedProperties(user)));
    }

    @PostMapping
    public ResponseEntity<?> addProperty(@RequestBody Property property, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403).body(Map.of("error", "Only landlords can list properties."));
        }
        // The body is bound straight onto the JPA entity, so a caller can send
        // any field, including "id". save() treats an entity that has an id as
        // an update, which would let a caller overwrite -- and, through the
        // owner assignment below, take over -- someone else's listing.
        // Creation must always insert a new row.
        property.setId(null);
        property.setOwner(user);
        property.setLandlordId(user.getId().toString());
        ResponseEntity<?> badMedia = rejectForeignMedia(user, property, null);
        if (badMedia != null) {
            return badMedia;
        }
        property.setLandlordName(user.getName());
        property.setLandlordPhone(user.getPhone() != null ? user.getPhone() : property.getLandlordPhone());

        // Sanitize admin/system-controlled fields that the client must
        // never set directly. Each of these has a dedicated server-side
        // flow (GPS verify, photo review, doc verify, endorsement) that
        // is the only legitimate way to earn these badges.
        property.setGpsVerified(false);
        property.setGpsVerifiedAt(null);
        property.setPhotoApproved(false);
        property.setPhotoRejected(false);
        property.setPhotoRejectionReason(null);
        property.setPhotoRejectedAt(null);
        property.setDocumentVerified(null);
        property.setLandlordEndorsed(false);
        property.setVerified(false);
        property.setViewCount(0);
        property.setSaveCount(0);
        property.setReportCount(null);
        // The community badge is earned only through other people's accurate
        // community checks (PropertyService.submitCommunityCheck), and the
        // ranking gives it weight, so it can't be claimed at creation.
        property.setCommunityVerified(false);
        property.setReportsReviewedAt(null);
        // The listing's age and its availability-check clock belong to the
        // server. Cleared here so addProperty stamps them with the current
        // time: a client-chosen future listedAt would count as "brand new"
        // forever in the ranking, and a far-future lastConfirmedAt would keep
        // the listing from ever being asked whether it is still available.
        property.setListedAt(null);
        property.setLastConfirmedAt(null);
        property.setRemindedAt(null);

        try {
            return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.addProperty(property)));
        } catch (DataIntegrityViolationException duplicate) {
            // Two requests with the same key arrived together and the other one
            // won the insert. Treat this one as its retry: save onto that listing.
            String key = property.getClientRequestId();
            if (key == null) {
                throw duplicate;
            }
            return ResponseEntity.ok(PropertyResponseDto.forOwner(
                    propertyService.addProperty(property)));
        }
    }

    // ── Presigned direct-to-R2 uploads ──────────────────────────────────────

    /**
     * Issues a short-lived presigned PUT URL so the client can upload photos
     * and videos directly to Cloudflare R2, bypassing this server's memory
     * and bandwidth limits. The server is not involved in the actual file
     * transfer — it only validates auth, generates a signed URL, and returns
     * the URL pair (upload target + permanent public URL).
     *
     * <p>Request body:
     * <pre>{@code
     *   {
     *     "type": "photo" | "video",
     *     "sizeBytes": "<file length in bytes; required, capped per type>",
     *     "contentType": "<optional; video/mp4 (default) or video/quicktime for videos>",
     *     "contentHash": "<optional SHA-256 hex of file bytes>"
     *   }
     * }</pre>
     *
     * <p>The URL is signed for exactly {@code sizeBytes} and the content type, so
     * the client must PUT a body of that length with the same {@code Content-Type}
     * header, and the bucket rejects anything else. Answers 413 when the file is
     * over the limit for its type (see {@link MediaUploadPolicy}).
     *
     * <p>If {@code contentHash} is provided and matches an existing upload,
     * the response short-circuits with {@code {"existing": true, "publicUrl": "..."}}.
     *
     * <p>Response (new upload):
     * <pre>{@code
     *   {
     *     "uploadUrl": "<presigned PUT URL, valid for 15-60 min>",
     *     "publicUrl": "<permanent public URL, readable after PUT>",
     *     "key":       "<R2 object key, e.g. properties/uuid.jpg>"
     *   }
     * }</pre>
     *
     * @param payload JSON body containing {@code type} ("photo" or "video").
     * @param user    Must be authenticated with {@link Role#LANDLORD}.
     */
    @PostMapping("/presign-upload")
    public ResponseEntity<?> presignUpload(
            @RequestBody Map<String, String> payload,
            @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Only landlords can upload property media."));
        }

        String type = payload.get("type");
        MediaUploadPolicy.UploadSpec spec;
        try {
            spec = MediaUploadPolicy.check(type, payload.get("sizeBytes"), payload.get("contentType"));
        } catch (MediaUploadPolicy.Rejection e) {
            return ResponseEntity.status(e.status()).body(Map.of("error", e.getMessage()));
        }

        // ── Dedup check: short-circuit if the same content was already uploaded ──
        String contentHash = payload.get("contentHash");
        if (contentHash != null && !contentHash.isBlank()) {
            Optional<MediaHash> existing = mediaHashRepository.findByContentHash(contentHash)
                    .filter(this::isStillServable);
            if (existing.isPresent()) {
                log.info(String.format("Dedup hit for user %s: hash=%s url=%s",
                        user.getUsername(), contentHash, existing.get().getPublicUrl()));
                return ResponseEntity.ok(Map.of(
                        "existing", true,
                        "publicUrl", existing.get().getPublicUrl()
                ));
            }
        }

        try {
            R2StorageService.PresignedUpload presign =
                    r2StorageService.generatePresignedPut(
                            "properties/", spec.contentType(), spec.extension(), spec.ttlMinutes(), spec.sizeBytes());

            log.info(String.format("Presigned %s upload for user %s: key=%s size=%d ttl=%dm",
                    type, user.getUsername(), presign.key(), spec.sizeBytes(), spec.ttlMinutes()));

            Map<String, Object> response = new HashMap<>();
            response.put("existing", false);
            response.put("uploadUrl", presign.uploadUrl());
            response.put("publicUrl", presign.publicUrl());
            response.put("key",       presign.key());
            return ResponseEntity.ok(response);
        } catch (IllegalStateException e) {
            log.warning("Presigned upload failed: " + e.getMessage());
            return ResponseEntity.status(503)
                    .body(Map.of("error", "Media uploads are unavailable right now. Please try again."));
        }
    }

    /**
     * Records a completed direct upload in the content-hash index so future
     * identical files can be short-circuited at the presign step.
     *
     * <p>Called by the client after a successful PUT to R2.
     *
     * <p>Request body:
     * <pre>{@code
     *   {
     *     "contentHash": "<SHA-256 hex>",
     *     "publicUrl":   "<permanent R2 public URL>",
     *     "key":         "<R2 object key>",
     *     "contentType": "image/jpeg" | "video/mp4" | ...,
     *     "sizeBytes":   "<file size in bytes>"
     *   }
     * }</pre>
     */
    @PostMapping("/confirm-upload")
    public ResponseEntity<?> confirmUpload(
            @RequestBody Map<String, String> payload,
            @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403)
                    .body(Map.of("error", "Only landlords can confirm uploads."));
        }

        String contentHash = payload.get("contentHash");
        String publicUrl   = payload.get("publicUrl");
        String key         = payload.get("key");
        String contentType = payload.get("contentType");
        String sizeBytesStr = payload.get("sizeBytes");

        if (contentHash == null || contentHash.isBlank() ||
            publicUrl == null || publicUrl.isBlank() ||
            key == null || key.isBlank() ||
            contentType == null || contentType.isBlank() ||
            sizeBytesStr == null || sizeBytesStr.isBlank()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "All fields required: contentHash, publicUrl, key, contentType, sizeBytes"));
        }

        long sizeBytes;
        try {
            sizeBytes = Long.parseLong(sizeBytesStr);
        } catch (NumberFormatException e) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "sizeBytes must be a number"));
        }

        // Idempotent: if the hash already exists, skip the insert.
        if (mediaHashRepository.findByContentHash(contentHash).isEmpty()) {
            // The dedup index maps a content hash to a URL that later uploaders of
            // the same bytes are handed back, so every field has to be provably
            // real: a URL in our own bucket that is exactly the object `key`
            // names, an object that exists, and (for photos) bytes that really
            // hash to contentHash. Otherwise one caller could point a hash at
            // someone else's file or at a file that is not what it claims.
            String r2Base = r2StorageService.getPublicBaseUrl();
            if (r2Base != null && !r2Base.isBlank()) {
                if (!MediaUrlPolicy.isOwnMedia(publicUrl, r2Base)) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "publicUrl must point to the configured R2 bucket."));
                }
                String expectedKey = MediaUrlPolicy.keyOf(publicUrl, r2Base);
                if (!expectedKey.equals(key)) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "publicUrl does not match key."));
                }
                if (!r2StorageService.exists(key)) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "No uploaded file found for that key."));
                }
                if (!contentType.startsWith("image/")) {
                    // Videos can be up to 500 MB, too big to re-hash here. They are not
                    // deduplicated, which is harmless: the upload itself already worked.
                    return ResponseEntity.ok(Map.of("recorded", false));
                }
                if (sizeBytes > MediaUploadPolicy.MAX_PHOTO_BYTES) {
                    return ResponseEntity.badRequest().body(Map.of("error", "sizeBytes is too large."));
                }
                if (!sha256Hex(r2StorageService.download(key)).equalsIgnoreCase(contentHash)) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "contentHash does not match the uploaded file."));
                }
            }
            MediaHash hash = new MediaHash(contentHash, publicUrl, key, contentType, sizeBytes);
            mediaHashRepository.save(hash);
            log.info(String.format("Recorded dedup hash for user %s: hash=%s key=%s size=%d",
                    user.getUsername(), contentHash, key, sizeBytes));
        }

        return ResponseEntity.ok(Map.of("recorded", true));
    }

    // ── Legacy upload endpoints (deprecated — use /presign-upload) ─────────

    /**
     * @deprecated Use {@code POST /api/properties/presign-upload} instead.
     *             This endpoint routes photo bytes through the application server
     *             via base64 JSON, limiting throughput and memory. Retained for
     *             backward compatibility with older clients.
     */
    @Deprecated
    @PostMapping("/upload-photo")
    public ResponseEntity<?> uploadPhoto(@RequestBody Map<String, String> payload, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403).body(Map.of("error", "Only landlords can upload property photos."));
        }
        String data = payload.get("data");
        if (data == null || data.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "data is required"));
        }

        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Photo data is not valid base64"));
        }
        if (bytes.length > MAX_PHOTO_BYTES) {
            return ResponseEntity.badRequest().body(Map.of("error", "Photo is too large (max 8MB)"));
        }

        try {
            String url = r2StorageService.uploadPublic(bytes);
            return ResponseEntity.ok(Map.of("url", url));
        } catch (IllegalStateException e) {
            log.warning("Property photo upload failed: " + e.getMessage());
            return ResponseEntity.status(503).body(Map.of(
                    "error", "Photo uploads aren't available right now. Please try again shortly."
            ));
        }
    }

    /**
     * @deprecated Use {@code POST /api/properties/presign-upload} with
     *             {@code type: "video"} instead. This endpoint routes the
     *             entire video through the application server as base64,
     *             consuming server memory and bandwidth unnecessarily.
     *             Retained for backward compatibility with older clients.
     */
    @Deprecated
    @PostMapping("/upload-video")
    public ResponseEntity<?> uploadVideo(@RequestBody Map<String, String> payload, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403).body(Map.of("error", "Only landlords can upload property videos."));
        }
        String data = payload.get("data");
        if (data == null || data.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "data is required"));
        }

        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(data);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", "Video data is not valid base64"));
        }
        if (bytes.length > MAX_VIDEO_BYTES) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "Video is too large (max 500MB). Consider using /presign-upload for large uploads."));
        }

        try {
            String url = r2StorageService.uploadPublic(bytes, "video/mp4", ".mp4");
            return ResponseEntity.ok(Map.of("url", url));
        } catch (IllegalStateException e) {
            log.warning("Property video upload failed: " + e.getMessage());
            return ResponseEntity.status(503).body(Map.of(
                    "error", "Video uploads aren't available right now. Please try again shortly."
            ));
        }
    }

    @GetMapping("/my-listings")
    public ResponseEntity<?> getMyListings(@AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        if (user.getRole() != Role.LANDLORD) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.getPropertiesByOwner(user)));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteProperty(@PathVariable Long id,
                                            @RequestParam(required = false) String reason,
                                            @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Property property = propertyService.getPropertyById(id);
        boolean isOwner = property.getOwner() != null && property.getOwner().getId().equals(user.getId())
                && user.getRole() == Role.LANDLORD;
        boolean isAdmin = user.getRole() == Role.ADMIN;
        if (!isOwner && !isAdmin) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        if (isAdmin) {
            // An admin's deletion is an audited admin action; the optional reason is kept in the log.
            adminListingService.deleteListing(user, id, reason);
        } else {
            propertyService.deleteProperty(id);
        }
        return ResponseEntity.ok(Map.of("message", "Deleted successfully"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> updateProperty(@PathVariable Long id, @RequestBody Property property, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Property existing = propertyService.getPropertyById(id);
        if (user.getRole() != Role.LANDLORD || existing.getOwner() == null || !existing.getOwner().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        ResponseEntity<?> badMedia = rejectForeignMedia(user, property, existing);
        if (badMedia != null) {
            return badMedia;
        }
        return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.updateProperty(id, property)));
    }

    /**
     * Toggles availability only. Deliberately separate from PUT /{id} --
     * that endpoint does a full field-by-field overwrite, so sending it
     * a client-reconstructed Property missing fields (house type,
     * amenities, deposit, etc.) silently wipes them. This is the only
     * safe way to flip "available" without knowing every other field.
     */
    @PatchMapping("/{id}/availability")
    public ResponseEntity<?> setAvailability(
            @PathVariable Long id,
            @RequestBody Map<String, Boolean> payload,
            @AuthenticationPrincipal User user
    ) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Boolean available = payload.get("available");
        if (available == null) {
            return ResponseEntity.badRequest().body(Map.of("error", "available is required"));
        }
        Property existing = propertyService.getPropertyById(id);
        if (user.getRole() != Role.LANDLORD || existing.getOwner() == null || !existing.getOwner().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.setAvailability(id, available)));
    }

    @GetMapping("/{id}")
    public PropertyResponseDto getPropertyById(@PathVariable Long id, @AuthenticationPrincipal User user) {
        Property property = propertyService.getPropertyDetail(id);
        requireVisibleTo(property, user);
        PropertyRiskService.PriceComparison comparison = propertyRiskService.getPriceComparison(property);
        return PropertyResponseDto.forViewer(property, comparison, user);
    }

    /**
     * One-tap publish for a draft from the dashboard, without reopening
     * the full listing wizard. Still enforced server-side by
     * PropertyService.publishDraft -- the phone-verification check
     * can't be skipped just because this is a shortcut. A draft going live
     * is also held to the media rules of saving a listing: a photo, video or
     * document that did not come through Roost is a 400. A listing that is
     * already live is not rechecked, so an older one can still be confirmed.
     */
    @PatchMapping("/{id}/publish")
    public ResponseEntity<?> publishDraft(@PathVariable Long id, @AuthenticationPrincipal User user) {
        if (user == null) {
            return ResponseEntity.status(401).body(Map.of("error", "Unauthorized"));
        }
        Property existing = propertyService.getPropertyById(id);
        if (user.getRole() != Role.LANDLORD || existing.getOwner() == null || !existing.getOwner().getId().equals(user.getId())) {
            return ResponseEntity.status(403).body(Map.of("error", "Unauthorized"));
        }
        if (!"PUBLISHED".equals(existing.getStatus())) {
            ResponseEntity<?> badMedia = rejectForeignMedia(user, existing, null);
            if (badMedia != null) {
                return badMedia;
            }
        }
        return ResponseEntity.ok(PropertyResponseDto.forOwner(propertyService.publishDraft(id)));
    }

    /**
     * Public (no auth) -- the endorsement token is a shareable link the
     * caretaker/agent sends to the property owner so they can review
     * and endorse the listing without needing a Roost account. Links get
     * forwarded, so they show no documents or verifier contact.
     */
    @GetMapping("/endorse/{token}")
    public ResponseEntity<?> getEndorsementListing(@PathVariable String token) {
        return ResponseEntity.ok(PropertyResponseDto.forEndorsementLink(propertyService.getByEndorsementToken(token)));
    }

    /**
     * The property owner confirms (endorses) a listing created by a
     * caretaker/agent on their behalf. No auth -- the token itself
     * serves as a proof-of-possession credential.
     */
    @PostMapping("/endorse/{token}")
    public ResponseEntity<?> endorseListing(@PathVariable String token, @RequestBody Map<String, String> body) {
        String verifierName = body.get("verifierName");
        String idToken = body.get("idToken");
        if (verifierName == null || verifierName.isBlank() || idToken == null || idToken.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error",
                    "Update Roost, then verify the owner's phone by SMS to endorse."));
        }
        return ResponseEntity.ok(PropertyResponseDto.forEndorsementLink(
                propertyService.endorseListing(token, verifierName, idToken)));
    }

    private static final String MEDIA_NOT_OURS =
            "Photos and videos must be uploaded through Roost.";

    private static final String DOCUMENT_NOT_OURS =
            "A document on this listing was not uploaded through Roost. Please upload it again.";

    /**
     * Whether a stored dedup entry can still be handed back: its URL is in our public
     * bucket and its file still exists. An older entry may point at a bucket we no
     * longer use, and a listing holding such a URL is refused when it is saved. With
     * no public bucket configured (local development) every entry stands.
     */
    private boolean isStillServable(MediaHash hash) {
        String base = publicMediaBase();
        if (base == null || base.isBlank()) {
            return true;
        }
        if (!MediaUrlPolicy.isOwnMedia(hash.getPublicUrl(), base)) {
            return false;
        }
        return r2StorageService.exists(MediaUrlPolicy.keyOf(hash.getPublicUrl(), base));
    }

    /** Our public bucket's base URL, or null when uploads are not configured (local development). */
    private String publicMediaBase() {
        return r2StorageService == null ? null : r2StorageService.getPublicBaseUrl();
    }

    /** The public media a listing refers to: photos and the video. Documents are private and checked apart. */
    private static List<String> mediaUrls(Property p) {
        List<String> urls = new java.util.ArrayList<>();
        if (p.getImageUrls() != null) urls.addAll(p.getImageUrls());
        if (p.getVideoUrl() != null) urls.add(p.getVideoUrl());
        return urls;
    }

    /**
     * A 400 response if the listing refers to media that did not come through Roost,
     * else null. Photos and the video must be in the public bucket; documents must
     * be private document references the caller owns. What the stored listing
     * ({@code existing}, or null for a new one) already held stays acceptable.
     */
    private ResponseEntity<?> rejectForeignMedia(User user, Property property, Property existing) {
        List<String> acceptedMedia = existing == null ? List.of() : mediaUrls(existing);
        if (!MediaUrlPolicy.foreignUrls(publicMediaBase(), mediaUrls(property), acceptedMedia).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", MEDIA_NOT_OURS));
        }
        List<String> acceptedDocuments = existing == null || existing.getDocumentUrls() == null
                ? List.of() : existing.getDocumentUrls();
        if (!propertyService.unusableDocuments(user, property.getDocumentUrls(), acceptedDocuments).isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", DOCUMENT_NOT_OURS));
        }
        return null;
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes);
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
