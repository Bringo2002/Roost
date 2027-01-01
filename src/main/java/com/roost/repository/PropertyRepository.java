package com.roost.repository;

import com.roost.model.Property;
import com.roost.model.User;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;

import java.util.Optional;

@Repository
public interface PropertyRepository extends JpaRepository<Property, Long> {

    List<Property> findByOwner(User owner);

    /** The listing this owner already created with this request key, if any. */
    Optional<Property> findByOwnerIdAndClientRequestId(Long ownerId, String clientRequestId);

    /**
     * Whether any listing still uses this public file as its cover photo,
     * gallery photo, document or video. Uploads are de-duplicated across
     * users, so the nightly file deletion checks this before removing one.
     */
    @Query("""
            SELECT COUNT(p) > 0 FROM Property p
            WHERE p.imageUrl = :url OR p.videoUrl = :url
               OR :url MEMBER OF p.imageUrls OR :url MEMBER OF p.documentUrls
            """)
    boolean isMediaUrlInUse(@Param("url") String url);

    /** Backs GET /my-listings, which maps every result through
     *  PropertyResponseDto (and therefore reads .getOwner() on each row)
     *  -- fetch-join the owner so a landlord's dashboard costs one query
     *  instead of one plus one owner SELECT per listing. */
    @EntityGraph(attributePaths = "owner")
    List<Property> findByOwnerOrderByIdDesc(User owner);

    /** Backs GET /api/v2/properties/my-listings (the paginated, slim-DTO
     *  version of /my-listings). Returns a Slice, not a Page: infinite scroll
     *  only needs "is there another page?", and Slice answers that by
     *  fetching size+1 rows instead of running a second COUNT(*) query.
     *
     *  `filter` mirrors the dashboard's filter chips and is applied here,
     *  not client-side, because the client only ever holds the pages it has
     *  scrolled through. The predicates below MUST stay identical to the
     *  ones in {@link #countOwnerListings} so a chip's badge count always
     *  equals the number of rows that chip lists:
     *    ALL       every listing
     *    PUBLISHED status PUBLISHED and still available
     *    DRAFT     status DRAFT
     *    RENTED    not available
     *
     *  Ordering: drafts first (they need the landlord's attention), then
     *  newest first; id DESC is the tiebreaker that makes offset paging
     *  deterministic. The owner is fetch-joined (a to-one join, so it can't
     *  multiply rows or force in-memory paging) to avoid one owner SELECT per
     *  row. Callers must pass an unsorted Pageable -- the ORDER BY lives here.
     *
     *  The slim DTO reads no @ElementCollection fields, so no collection
     *  loading is triggered at all. */
    @Query("SELECT p FROM Property p JOIN FETCH p.owner "
            + "WHERE p.owner = :owner AND ("
            + "  :filter = 'ALL' "
            + "  OR (:filter = 'PUBLISHED' AND p.status = 'PUBLISHED' AND p.available = true) "
            + "  OR (:filter = 'DRAFT' AND p.status = 'DRAFT') "
            + "  OR (:filter = 'RENTED' AND p.available = false)) "
            + "ORDER BY CASE WHEN p.status = 'DRAFT' THEN 0 ELSE 1 END, p.id DESC")
    Slice<Property> findOwnerListingsPage(@Param("owner") User owner,
                                          @Param("filter") String filter,
                                          Pageable pageable);

    /** Per-bucket totals for the dashboard's stats header and filter-chip
     *  badges, computed over ALL of an owner's listings in one aggregate
     *  query. With pagination the client can no longer count what it has
     *  loaded -- it would only ever see the pages scrolled so far. Any field
     *  can be null when the owner has no listings (SUM over zero rows). */
    interface OwnerListingCounts {
        Long getTotal();
        Long getDrafts();
        Long getAvailable();
        Long getRented();
        Long getVerified();
    }

    @Query("SELECT COUNT(p) AS total, "
            + "SUM(CASE WHEN p.status = 'DRAFT' THEN 1L ELSE 0L END) AS drafts, "
            + "SUM(CASE WHEN p.status = 'PUBLISHED' AND p.available = true THEN 1L ELSE 0L END) AS available, "
            + "SUM(CASE WHEN p.available = false THEN 1L ELSE 0L END) AS rented, "
            + "SUM(CASE WHEN p.verified = true THEN 1L ELSE 0L END) AS verified "
            + "FROM Property p WHERE p.owner = :owner")
    OwnerListingCounts countOwnerListings(@Param("owner") User owner);

    Optional<Property> findByEndorsementToken(String endorsementToken);

    /** Backs the saved-properties list, which is also mapped through
     *  PropertyResponseDto -- same owner fetch-join reasoning as
     *  findByOwnerOrderByIdDesc above. */
    @EntityGraph(attributePaths = "owner")
    List<Property> findByIdIn(Collection<Long> ids);

    /** Live listings due for the 7-day "still available?" reminder -- no
     *  reminder sent yet, and it's been long enough since last confirmed.
     *  Only PUBLISHED ones: a draft isn't on the market, so there is nothing
     *  to confirm, and pausing it would leave it hidden once it is published. */
    List<Property> findByStatusAndAvailableTrueAndRemindedAtIsNullAndLastConfirmedAtBefore(
            String status, LocalDateTime threshold);

    /** Live listings whose reminder grace period has expired with no response. */
    List<Property> findByStatusAndAvailableTrueAndRemindedAtIsNotNullAndRemindedAtBefore(
            String status, LocalDateTime threshold);

    List<Property> findByPhotoApprovedFalseAndPhotoRejectedFalse();

    /** Listings that have submitted documents no admin has accepted yet.
     *  A null flag counts as not accepted: createProperty resets it to null,
     *  while the column default is false. */
    @Query("select distinct p from Property p where p.documentUrls is not empty "
            + "and (p.documentVerified is null or p.documentVerified = false) "
            + "order by p.id")
    List<Property> findPendingDocumentReview();

    /**
     * Published listings that could be compared with one another on price:
     * the same house type and bedroom count, in the same country, and
     * recent enough that the price is still what the landlord is asking.
     * This is the single definition of "comparable" behind the fair-price
     * line, the market estimate, the below-market flag and the similar
     * listings list (see ComparableListingFinder); the two methods differ
     * only in how "nearby" is decided.
     *
     * <p>Rows saved before these columns existed can hold NULLs, so a NULL
     * country is read as "KE" (the entity's own default) and a listing with
     * no date at all is kept rather than dropped. The recency date is the
     * last time the landlord confirmed or edited the listing, falling back
     * to when it was listed.
     */
    @Query("SELECT p FROM Property p WHERE p.status = 'PUBLISHED' " +
           "AND p.houseType = :houseType AND p.bedrooms = :bedrooms " +
           "AND COALESCE(p.country, 'KE') = :country " +
           "AND p.location = :location AND p.id <> :excludeId " +
           "AND (COALESCE(p.lastConfirmedAt, p.listedAt) IS NULL " +
           "OR COALESCE(p.lastConfirmedAt, p.listedAt) >= :since)")
    List<Property> findComparablesByLocation(
            @Param("houseType") String houseType,
            @Param("bedrooms") int bedrooms,
            @Param("country") String country,
            @Param("location") String location,
            @Param("since") LocalDateTime since,
            @Param("excludeId") Long excludeId,
            Pageable pageable);

    /**
     * The same comparable set as {@link #findComparablesByLocation}, for
     * listings inside a latitude/longitude box. The box is only a cheap
     * pre-filter on plain columns: the caller measures the real distance
     * and discards the corners. The distance is deliberately not computed
     * in SQL: the usual {@code acos(cos*cos*cos + sin*sin)} form can round
     * to just above 1 for two listings pinned on the same spot (units in
     * one building), and Postgres answers that with "input is out of
     * range", which would fail the whole detail page.
     */
    @Query("SELECT p FROM Property p WHERE p.status = 'PUBLISHED' " +
           "AND p.houseType = :houseType AND p.bedrooms = :bedrooms " +
           "AND COALESCE(p.country, 'KE') = :country " +
           "AND p.id <> :excludeId " +
           "AND p.latitude BETWEEN :minLat AND :maxLat " +
           "AND p.longitude BETWEEN :minLng AND :maxLng " +
           "AND (COALESCE(p.lastConfirmedAt, p.listedAt) IS NULL " +
           "OR COALESCE(p.lastConfirmedAt, p.listedAt) >= :since)")
    List<Property> findComparablesInBox(
            @Param("houseType") String houseType,
            @Param("bedrooms") int bedrooms,
            @Param("country") String country,
            @Param("minLat") double minLat,
            @Param("maxLat") double maxLat,
            @Param("minLng") double minLng,
            @Param("maxLng") double maxLng,
            @Param("since") LocalDateTime since,
            @Param("excludeId") Long excludeId,
            Pageable pageable);

    /**
     * One page of the PUBLISHED feed: no availability or coordinate
     * requirement (an unavailable listing still shows with a "Taken" badge
     * client-side, and a listing without pinned coordinates still shows,
     * just without a distance label). Newest-first, matching the /filter
     * endpoint's own newest-first default when no location is given.
     */
    // owner is fetch-joined below (LEFT, since a listing can have a null
    // owner in legacy data) so this list query -- mapped through
    // PropertyResponseDto per row -- costs one query, not one plus one
    // owner SELECT per property. A to-one fetch join is safe to combine
    // with Pageable, unlike a fetch join on imageUrls/customAmenities/
    // etc., which would force in-memory pagination -- those use
    // @BatchSize on the entity instead.
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE p.status = 'PUBLISHED' ORDER BY p.id DESC")
    List<Property> findByStatusPublishedPaged(Pageable pageable);

    /**
     * One page of one country's PUBLISHED feed, newest first. A listing with
     * no country is Kenyan, the entity's own default.
     */
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE p.status = 'PUBLISHED' " +
           "AND COALESCE(p.country, 'KE') = :country ORDER BY p.id DESC")
    List<Property> findPublishedInCountryPaged(@Param("country") String country, Pageable pageable);

    /**
     * One page of one country's PUBLISHED feed, nearest first. The country is
     * the only boundary, so there is no distance box. A listing with no
     * coordinates is sorted last, and {@code id} breaks distance ties.
     */
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE p.status = 'PUBLISHED' " +
           "AND COALESCE(p.country, 'KE') = :country " +
           "ORDER BY (CASE WHEN p.latitude IS NULL OR p.longitude IS NULL THEN 999999 ELSE " +
           GeoSql.DISTANCE_KM + " END) ASC, p.id ASC")
    List<Property> findPublishedInCountryPagedSortedByDistance(
            @Param("country") String country,
            @Param("lat") double lat,
            @Param("lng") double lng,
            Pageable pageable);

    /**
     * One page of the public feed around a position. Pinned listings
     * outside the box are left out, so a browse in one city does not
     * continue into listings pinned in another. A listing with no
     * coordinates is kept and sorted last: it cannot be placed in the
     * box, and dropping it would hide it from every located browse.
     * {@code id} breaks distance ties so a page boundary cannot repeat
     * or skip a row.
     */
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE p.status = 'PUBLISHED' AND (" +
           "(p.latitude IS NOT NULL AND p.longitude IS NOT NULL AND " +
           "p.latitude BETWEEN :minLat AND :maxLat AND p.longitude BETWEEN :minLng AND :maxLng) " +
           "OR p.latitude IS NULL OR p.longitude IS NULL) " +
           "ORDER BY (CASE WHEN p.latitude IS NULL OR p.longitude IS NULL THEN 999999 ELSE " +
           GeoSql.DISTANCE_KM + " END) ASC, p.id ASC")
    List<Property> findByStatusPublishedPagedSortedByDistance(
            @Param("lat") double lat,
            @Param("lng") double lng,
            @Param("minLat") double minLat,
            @Param("maxLat") double maxLat,
            @Param("minLng") double minLng,
            @Param("maxLng") double maxLng,
            Pageable pageable);

    /**
     * Backs the public host-profile page: only that owner's PUBLISHED
     * listings, newest-first, paginated. Unlike findByOwnerOrderByIdDesc
     * (the landlord's own dashboard, which shows every status), this is
     * shown to other visitors, so drafts/unpublished listings must not
     * leak through. owner is fetch-joined for the same reason as
     * findByStatusPublishedPaged -- PropertyResponseDto reads it per row.
     */
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE p.owner.id = :ownerId AND p.status = 'PUBLISHED' ORDER BY p.id DESC")
    List<Property> findByOwnerIdAndStatusPublishedPaged(@Param("ownerId") Long ownerId, Pageable pageable);

    /**
     * The lat/lng BETWEEN bounds are a cheap square-shaped pre-filter
     * (computed in PropertyService.getNearby, always a superset of the
     * true circle) applied before the expensive trig distance calc, so
     * rows well outside the search radius never reach the trig distance at
     * all. The trig expression itself still runs twice per remaining
     * row (WHERE + ORDER BY) -- JPQL can't alias it for reuse without
     * switching this off entities onto a DTO/tuple projection -- but
     * that's now happening over a small candidate set instead of every
     * published listing in the database. Results are identical to the
     * previous query; this only changes how many rows pay for the trig
     * math to get there.
     *
     * Paged: ordered by distance, then by id, so listings at the same
     * distance keep a stable order from one page to the next instead of
     * repeating or skipping across a page boundary.
     */
    @Query("SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE " +
           "p.status = 'PUBLISHED' AND " +
           "p.available = true AND " +
           "p.latitude IS NOT NULL AND p.longitude IS NOT NULL AND " +
           "p.latitude BETWEEN :minLat AND :maxLat AND " +
           "p.longitude BETWEEN :minLng AND :maxLng AND " +
           GeoSql.DISTANCE_KM + " < :radiusKm " +
           "ORDER BY " + GeoSql.DISTANCE_KM + " ASC, p.id ASC")
    List<Property> findNearby(@Param("lat") double lat,
                               @Param("lng") double lng,
                               @Param("radiusKm") double radiusKm,
                               @Param("minLat") double minLat,
                               @Param("maxLat") double maxLat,
                               @Param("minLng") double minLng,
                               @Param("maxLng") double maxLng,
                               Pageable pageable);

    /**
     * Free-text search doc (applies to both `q`-bearing queries below).
     *
     * `q` is pre-tokenized server-side (PropertyService#tokenizeSearchQuery)
     * into up to 6 lowercase words, padded with nulls -- a
     * JPQL query is fixed at compile time, so a variable-arity "AND every
     * word matches somewhere" can't be expressed directly the way the
     * houseType/minPrice/etc. null-checks are. Each token independently
     * requires a match in title, buildingName, location, description,
     * houseType, nearbyFacilities, or customAmenities (any one field is
     * enough per token; different tokens can match different fields).
     * A null token (the query had fewer than 6 words) always
     * passes, so a short or absent `q` behaves exactly as if these
     * clauses weren't there at all.
     *
     * Deliberately NOT covered: the ~20 boolean amenity columns (pool,
     * gym, ac, ...). Matching "pool" against p.pool = true per token
     * would multiply this clause by every amenity column; amenity-word
     * search still happens client-side (PropertySearch, roost_app) over
     * whatever page was already fetched. Structured filters the app
     * already extracts from the query text (furnished, parking, wifi,
     * water, security) go through the existing typed params above, not
     * `q`.
     *
     * Order: whatever Sort the caller puts on the Pageable (newest-first is
     * Sort.by(DESC, "id"), price is Sort.by("price"), ...), so every order
     * that is neither nearest nor ranked shares this one query. Include id as
     * a tie-breaker or page boundaries can repeat or skip rows.
     *
     * Area: the optional minLat/maxLat/minLng/maxLng bounds work like the ones
     * on filterPropertiesSortedByDistance. All four null means no area limit.
     * When set, a listing outside the box is excluded unless
     * {@code roost_search_escapes_area} says the query names that listing's
     * location, building, or exact title. A description mention of another
     * city does not escape the box.
     *
     * Matching and typos live in {@code roost_token_matches} (V20): substring
     * match on the searchable fields, plus a strict word-similarity typo on
     * the title, building name, and location for tokens of 6+ characters.
     * Each token must match. Word order does not matter.
     */
    // The /filter queries return unavailable listings too, like the public
    // feed, always after every available one. The sort a caller passes on the
    // Pageable is appended after that.
    @Query("""
          SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE
          p.status = 'PUBLISHED' AND
          (:houseType IS NULL OR p.houseType = :houseType) AND
          (:minPrice IS NULL OR p.price >= :minPrice) AND
          (:maxPrice IS NULL OR p.price <= :maxPrice) AND
          (:bedrooms IS NULL OR p.bedrooms >= :bedrooms) AND
          (:furnished IS NULL OR p.furnished = :furnished) AND
          (:parking IS NULL OR p.parking = :parking) AND
          (:wifi IS NULL OR p.wifi = :wifi) AND
          (:water IS NULL OR p.water = :water) AND
          (:security IS NULL OR p.security = :security) AND
          (:verified IS NULL OR p.verified = :verified) AND
          (
            (:minLat IS NULL AND :maxLat IS NULL AND :minLng IS NULL AND :maxLng IS NULL)
            OR (
              p.latitude IS NOT NULL AND p.longitude IS NOT NULL
              AND p.latitude >= :minLat AND p.latitude <= :maxLat
              AND p.longitude >= :minLng AND p.longitude <= :maxLng
            )
            OR function('roost_search_escapes_area', p.title, p.buildingName, p.location, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) = true
          )
          AND (CAST(:token1 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token1 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token1 AS string)) = true)
          )
          AND (CAST(:token2 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token2 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token2 AS string)) = true)
          )
          AND (CAST(:token3 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token3 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token3 AS string)) = true)
          )
          AND (CAST(:token4 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token4 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token4 AS string)) = true)
          )
          AND (CAST(:token5 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token5 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token5 AS string)) = true)
          )
          AND (CAST(:token6 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token6 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token6 AS string)) = true)
          )
            ORDER BY CASE WHEN p.available = false THEN 1 ELSE 0 END
          """)
    List<Property> filterProperties(
            @Param("houseType") String houseType,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("bedrooms") Integer bedrooms,
            @Param("furnished") Boolean furnished,
            @Param("parking") Boolean parking,
            @Param("wifi") Boolean wifi,
            @Param("water") Boolean water,
            @Param("security") Boolean security,
            @Param("verified") Boolean verified,
            @Param("token1") String token1,
            @Param("token2") String token2,
            @Param("token3") String token3,
            @Param("token4") String token4,
            @Param("token5") String token5,
            @Param("token6") String token6,
            @Param("minLat") Double minLat,
            @Param("maxLat") Double maxLat,
            @Param("minLng") Double minLng,
            @Param("maxLng") Double maxLng,
            Pageable pageable);

    /**
     * Same rows as {@link #filterProperties}, ordered by text relevance
     * ({@code roost_search_rank}) then newest id. Callers pass an unsorted
     * pageable: the ORDER BY lives here. With no tokens the rank is 0 and
     * the order is newest-first, but {@link #filterProperties} is the method
     * that honours an explicit price or newest sort.
     */
    @Query("""
          SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE
          p.status = 'PUBLISHED' AND
          (:houseType IS NULL OR p.houseType = :houseType) AND
          (:minPrice IS NULL OR p.price >= :minPrice) AND
          (:maxPrice IS NULL OR p.price <= :maxPrice) AND
          (:bedrooms IS NULL OR p.bedrooms >= :bedrooms) AND
          (:furnished IS NULL OR p.furnished = :furnished) AND
          (:parking IS NULL OR p.parking = :parking) AND
          (:wifi IS NULL OR p.wifi = :wifi) AND
          (:water IS NULL OR p.water = :water) AND
          (:security IS NULL OR p.security = :security) AND
          (:verified IS NULL OR p.verified = :verified) AND
          (
            (:minLat IS NULL AND :maxLat IS NULL AND :minLng IS NULL AND :maxLng IS NULL)
            OR (
              p.latitude IS NOT NULL AND p.longitude IS NOT NULL
              AND p.latitude >= :minLat AND p.latitude <= :maxLat
              AND p.longitude >= :minLng AND p.longitude <= :maxLng
            )
            OR function('roost_search_escapes_area', p.title, p.buildingName, p.location, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) = true
          )
          AND (CAST(:token1 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token1 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token1 AS string)) = true)
          )
          AND (CAST(:token2 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token2 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token2 AS string)) = true)
          )
          AND (CAST(:token3 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token3 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token3 AS string)) = true)
          )
          AND (CAST(:token4 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token4 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token4 AS string)) = true)
          )
          AND (CAST(:token5 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token5 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token5 AS string)) = true)
          )
          AND (CAST(:token6 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token6 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token6 AS string)) = true)
          )
          ORDER BY CASE WHEN p.available = false THEN 1 ELSE 0 END, function('roost_search_rank', p.title, p.buildingName, p.location, p.description, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) DESC, p.id DESC
          """)
    List<Property> filterPropertiesByRelevance(
            @Param("houseType") String houseType,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("bedrooms") Integer bedrooms,
            @Param("furnished") Boolean furnished,
            @Param("parking") Boolean parking,
            @Param("wifi") Boolean wifi,
            @Param("water") Boolean water,
            @Param("security") Boolean security,
            @Param("verified") Boolean verified,
            @Param("token1") String token1,
            @Param("token2") String token2,
            @Param("token3") String token3,
            @Param("token4") String token4,
            @Param("token5") String token5,
            @Param("token6") String token6,
            @Param("minLat") Double minLat,
            @Param("maxLat") Double maxLat,
            @Param("minLng") Double minLng,
            @Param("maxLng") Double maxLng,
            Pageable pageable);

    /**
     * Same filters as {@link #filterPropertiesByRelevance}, but a token may
     * also be a close typo of a word in the title, building name, or location.
     * The service calls this only when the exact query returned nothing on
     * the first page, so the per-word similarity check stays off the hot path.
     * Ordered by the same relevance rank, then newest id.
     */
    @Query("""
          SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE
          p.status = 'PUBLISHED' AND
          (:houseType IS NULL OR p.houseType = :houseType) AND
          (:minPrice IS NULL OR p.price >= :minPrice) AND
          (:maxPrice IS NULL OR p.price <= :maxPrice) AND
          (:bedrooms IS NULL OR p.bedrooms >= :bedrooms) AND
          (:furnished IS NULL OR p.furnished = :furnished) AND
          (:parking IS NULL OR p.parking = :parking) AND
          (:wifi IS NULL OR p.wifi = :wifi) AND
          (:water IS NULL OR p.water = :water) AND
          (:security IS NULL OR p.security = :security) AND
          (:verified IS NULL OR p.verified = :verified) AND
          (
            (:minLat IS NULL AND :maxLat IS NULL AND :minLng IS NULL AND :maxLng IS NULL)
            OR (
              p.latitude IS NOT NULL AND p.longitude IS NOT NULL
              AND p.latitude >= :minLat AND p.latitude <= :maxLat
              AND p.longitude >= :minLng AND p.longitude <= :maxLng
            )
            OR function('roost_search_escapes_area', p.title, p.buildingName, p.location, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) = true
          )
          AND (CAST(:token1 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token1 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token1 AS string)) = true)
          )
          AND (CAST(:token2 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token2 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token2 AS string)) = true)
          )
          AND (CAST(:token3 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token3 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token3 AS string)) = true)
          )
          AND (CAST(:token4 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token4 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token4 AS string)) = true)
          )
          AND (CAST(:token5 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token5 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token5 AS string)) = true)
          )
          AND (CAST(:token6 AS string) IS NULL OR
              function('roost_token_matches_fuzzy', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token6 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token6 AS string)) = true)
          )
          ORDER BY CASE WHEN p.available = false THEN 1 ELSE 0 END, function('roost_search_rank', p.title, p.buildingName, p.location, p.description, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) DESC, p.id DESC
          """)
    List<Property> filterPropertiesFuzzy(
            @Param("houseType") String houseType,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("bedrooms") Integer bedrooms,
            @Param("furnished") Boolean furnished,
            @Param("parking") Boolean parking,
            @Param("wifi") Boolean wifi,
            @Param("water") Boolean water,
            @Param("security") Boolean security,
            @Param("verified") Boolean verified,
            @Param("token1") String token1,
            @Param("token2") String token2,
            @Param("token3") String token3,
            @Param("token4") String token4,
            @Param("token5") String token5,
            @Param("token6") String token6,
            @Param("minLat") Double minLat,
            @Param("maxLat") Double maxLat,
            @Param("minLng") Double minLng,
            @Param("maxLng") Double maxLng,
            Pageable pageable);

    /**
     * Same filters and free-text matching as the token-bearing
     * filterProperties above, ordered by text relevance and then the stored ranking score
     * (ListingRankScore, refreshed hourly by ListingRankingTask). With no
     * text tokens the relevance rank is 0, so the order is the score, highest
     * first, and ties break newest-first so paging stays stable.
     *
     * A listing with no score row yet (published since the last run) is
     * ordered as if it scored {@code unscoredScore}, so a brand-new listing
     * lands mid-feed rather than at the very bottom for up to an hour. The
     * caller supplies the value (see ListingRankingFormula.UNSCORED_SCORE)
     * so it stays defined next to the formula, not in a query string.
     *
     * The WHERE clause is deliberately a copy of the one above: JPQL has no
     * way to share a predicate between two {@code @Query}s short of
     * extracting string constants, which would touch every existing query.
     * If you change the filters or the matching, change both.
     *
     * Scores can change between two page requests (the job runs hourly), so
     * a listing may appear on two pages or none when it happens mid-scroll.
     * Callers must pass an unsorted Pageable -- the ORDER BY lives here.
     *
     * Area bounds (minLat/maxLat/minLng/maxLng) behave as on filterProperties:
     * all null means no limit, and a bound excludes ungeocoded listings.
     */
    @Query("""
          SELECT p FROM Property p LEFT JOIN FETCH p.owner
          LEFT JOIN ListingRankScore r ON r.propertyId = p.id WHERE
          p.status = 'PUBLISHED' AND
          (:houseType IS NULL OR p.houseType = :houseType) AND
          (:minPrice IS NULL OR p.price >= :minPrice) AND
          (:maxPrice IS NULL OR p.price <= :maxPrice) AND
          (:bedrooms IS NULL OR p.bedrooms >= :bedrooms) AND
          (:furnished IS NULL OR p.furnished = :furnished) AND
          (:parking IS NULL OR p.parking = :parking) AND
          (:wifi IS NULL OR p.wifi = :wifi) AND
          (:water IS NULL OR p.water = :water) AND
          (:security IS NULL OR p.security = :security) AND
          (:verified IS NULL OR p.verified = :verified) AND
          (
            (:minLat IS NULL AND :maxLat IS NULL AND :minLng IS NULL AND :maxLng IS NULL)
            OR (
              p.latitude IS NOT NULL AND p.longitude IS NOT NULL
              AND p.latitude >= :minLat AND p.latitude <= :maxLat
              AND p.longitude >= :minLng AND p.longitude <= :maxLng
            )
            OR function('roost_search_escapes_area', p.title, p.buildingName, p.location, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) = true
          )
          AND (CAST(:token1 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token1 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token1 AS string)) = true)
          )
          AND (CAST(:token2 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token2 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token2 AS string)) = true)
          )
          AND (CAST(:token3 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token3 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token3 AS string)) = true)
          )
          AND (CAST(:token4 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token4 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token4 AS string)) = true)
          )
          AND (CAST(:token5 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token5 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token5 AS string)) = true)
          )
          AND (CAST(:token6 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token6 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token6 AS string)) = true)
          )
          ORDER BY CASE WHEN p.available = false THEN 1 ELSE 0 END, function('roost_search_rank', p.title, p.buildingName, p.location, p.description, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) DESC, COALESCE(r.score, :unscoredScore) DESC, p.id DESC
          """)
    List<Property> filterPropertiesRecommended(
            @Param("houseType") String houseType,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("bedrooms") Integer bedrooms,
            @Param("furnished") Boolean furnished,
            @Param("parking") Boolean parking,
            @Param("wifi") Boolean wifi,
            @Param("water") Boolean water,
            @Param("security") Boolean security,
            @Param("verified") Boolean verified,
            @Param("token1") String token1,
            @Param("token2") String token2,
            @Param("token3") String token3,
            @Param("token4") String token4,
            @Param("token5") String token5,
            @Param("token6") String token6,
            @Param("minLat") Double minLat,
            @Param("maxLat") Double maxLat,
            @Param("minLng") Double minLng,
            @Param("maxLng") Double maxLng,
            @Param("unscoredScore") double unscoredScore,
            Pageable pageable);


    /**
     * Same as the paginated filterProperties above but distance-sorted;
     * see that method's doc for the `q`/token parameters.
     *
     * The optional bounding-box params (minLat/maxLat/minLng/maxLng)
     * are a rectangular pre-filter around the caller's position. A
     * listing outside that box is still returned when the query names
     * its location, building, or exact title. When all four bounds are
     * null there is no area limit.
     *
     * Order is text relevance, then distance, then id. With no text
     * tokens the relevance is 0, so the order is nearest-first and id
     * breaks ties. A listing with no coordinates sorts after pinned ones.
     */
    @Query("""
          SELECT p FROM Property p LEFT JOIN FETCH p.owner WHERE
          p.status = 'PUBLISHED' AND
          (:houseType IS NULL OR p.houseType = :houseType) AND
          (:minPrice IS NULL OR p.price >= :minPrice) AND
          (:maxPrice IS NULL OR p.price <= :maxPrice) AND
          (:bedrooms IS NULL OR p.bedrooms >= :bedrooms) AND
          (:furnished IS NULL OR p.furnished = :furnished) AND
          (:parking IS NULL OR p.parking = :parking) AND
          (:wifi IS NULL OR p.wifi = :wifi) AND
          (:water IS NULL OR p.water = :water) AND
          (:security IS NULL OR p.security = :security) AND
          (:verified IS NULL OR p.verified = :verified) AND
          (
            (:minLat IS NULL AND :maxLat IS NULL AND :minLng IS NULL AND :maxLng IS NULL)
            OR (
              p.latitude IS NOT NULL AND p.longitude IS NOT NULL
              AND p.latitude >= :minLat AND p.latitude <= :maxLat
              AND p.longitude >= :minLng AND p.longitude <= :maxLng
            )
            OR function('roost_search_escapes_area', p.title, p.buildingName, p.location, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) = true
          )
          AND (CAST(:token1 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token1 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token1 AS string)) = true)
          )
          AND (CAST(:token2 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token2 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token2 AS string)) = true)
          )
          AND (CAST(:token3 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token3 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token3 AS string)) = true)
          )
          AND (CAST(:token4 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token4 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token4 AS string)) = true)
          )
          AND (CAST(:token5 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token5 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token5 AS string)) = true)
          )
          AND (CAST(:token6 AS string) IS NULL OR
              function('roost_token_matches', p.title, p.buildingName, p.location, p.description, p.houseType, p.nearbyFacilities, CAST(:token6 AS string)) = true OR
              EXISTS (SELECT ca FROM Property p2 JOIN p2.customAmenities ca WHERE p2.id = p.id AND function('roost_contains', ca, CAST(:token6 AS string)) = true)
          )
          """ + " ORDER BY CASE WHEN p.available = false THEN 1 ELSE 0 END, function('roost_search_rank', p.title, p.buildingName, p.location, p.description, CAST(:token1 AS string), CAST(:token2 AS string), CAST(:token3 AS string), CAST(:token4 AS string), CAST(:token5 AS string), CAST(:token6 AS string)) DESC, " + GeoSql.DISTANCE_KM + " ASC, p.id ASC")
    List<Property> filterPropertiesSortedByDistance(
            @Param("houseType") String houseType,
            @Param("minPrice") Double minPrice,
            @Param("maxPrice") Double maxPrice,
            @Param("bedrooms") Integer bedrooms,
            @Param("furnished") Boolean furnished,
            @Param("parking") Boolean parking,
            @Param("wifi") Boolean wifi,
            @Param("water") Boolean water,
            @Param("security") Boolean security,
            @Param("verified") Boolean verified,
            @Param("token1") String token1,
            @Param("token2") String token2,
            @Param("token3") String token3,
            @Param("token4") String token4,
            @Param("token5") String token5,
            @Param("token6") String token6,
            @Param("lat") double lat,
            @Param("lng") double lng,
            @Param("minLat") Double minLat,
            @Param("maxLat") Double maxLat,
            @Param("minLng") Double minLng,
            @Param("maxLng") Double maxLng,
            Pageable pageable);

    /** Just what the nearby-facilities backfill needs, so it never loads whole entities. */
    interface GeoPoint {
        Long getId();

        Double getLatitude();

        Double getLongitude();
    }

    /**
     * GPS-verified listings that have never had a facilities lookup
     * (nearbyFacilities IS NULL). A completed lookup that found nothing is
     * stored as "[]", so it is NOT returned here and isn't re-queried;
     * a failed lookup stores nothing, so it is.
     */
    @Query("select p.id as id, p.latitude as latitude, p.longitude as longitude "
            + "from Property p "
            + "where p.gpsVerified = true and p.nearbyFacilities is null "
            + "and p.latitude is not null and p.longitude is not null "
            + "order by p.id")
    List<GeoPoint> findGpsVerifiedMissingNearbyFacilities(Pageable pageable);

    /**
     * Listing ids after {@code after}, in order: one page of the photo thumbnail
     * backfill. Keyset paging on the id, so a page costs the same however far
     * the backfill has got and a listing saved meanwhile cannot shift it.
     */
    @Query("select p.id from Property p where p.id > :after order by p.id")
    List<Long> findIdsAfter(@Param("after") long after, Pageable pageable);

    /** Cover photo URLs of the given listings; see {@link #findIdsAfter}. */
    @Query("select p.imageUrl from Property p where p.id in :ids and p.imageUrl is not null")
    List<String> findCoverPhotoUrls(@Param("ids") Collection<Long> ids);

    /** Gallery photo URLs of the given listings; see {@link #findIdsAfter}. */
    @Query("select u from Property p join p.imageUrls u where p.id in :ids")
    List<String> findGalleryPhotoUrls(@Param("ids") Collection<Long> ids);

    /**
     * Writes only the facilities column. A targeted UPDATE (rather than
     * load + save) so a lookup that took seconds can't overwrite fields the
     * landlord edited in the meantime.
     */
    @Transactional
    @Modifying
    @Query("update Property p set p.nearbyFacilities = :json where p.id = :id")
    int updateNearbyFacilities(@Param("id") Long id, @Param("json") String json);

    /**
     * Which of the given ids belong to an existing listing. Selects ids
     * only, so checking a batch of up to a few dozen ids never loads
     * Property entities or their collections -- used by the listing-event
     * endpoint, which is called far more often than any detail view.
     * Callers must not pass an empty collection.
     */
    @Query("select p.id from Property p where p.id in :ids")
    List<Long> findExistingIds(@Param("ids") Collection<Long> ids);

    /**
     * The listing attributes the ranking formula reads, without loading
     * whole entities or their collections. Risk flags are counted
     * separately ({@link #countRiskFlagsOfPublished()}) so this query stays
     * a flat, join-free scan.
     */
    interface RankingInput {
        Long getId();

        LocalDateTime getListedAt();

        Boolean getPhotoApproved();

        Boolean getVerified();

        Boolean getGpsVerified();

        Boolean getCommunityVerified();
    }

    /**
     * Every listing a tenant can currently see (published and available),
     * which is the set that gets a ranking score. Loads the whole set in one
     * query: fine while published listings number in the thousands; page it
     * with a keyset on id once they number in the hundreds of thousands.
     */
    @Query("select p.id as id, p.listedAt as listedAt, p.photoApproved as photoApproved, "
            + "p.verified as verified, p.gpsVerified as gpsVerified, "
            + "p.communityVerified as communityVerified "
            + "from Property p where p.status = 'PUBLISHED' and p.available = true")
    List<RankingInput> findRankingInputs();

    /** Number of risk flags on one listing; listings with none are absent. */
    interface RiskFlagCount {
        Long getPropertyId();

        long getFlagCount();
    }

    /** Risk-flag counts for the same published, available set, in one grouped query. */
    @Query("select p.id as propertyId, count(f) as flagCount "
            + "from Property p join p.riskFlags f "
            + "where p.status = 'PUBLISHED' and p.available = true "
            + "group by p.id")
    List<RiskFlagCount> countRiskFlagsOfPublished();

    /** A listing's country (ISO 3166-1 alpha-2), without loading the listing; empty when it has none. */
    @Query("select p.country from Property p where p.id = :id")
    Optional<String> findCountryById(@Param("id") Long id);

    /**
     * @param organisationId the publishing organisation
     * @param contactUser    the person
     * @return whether they are the named contact of any of its listings
     */
    boolean existsByPublisherOrganisation_IdAndContactUser(Long organisationId, User contactUser);
}
