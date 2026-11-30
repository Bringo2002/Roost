package com.roost.repository;

import com.roost.model.ListingEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;

/**
 * Write-heavy log repository for {@link ListingEvent}. The only read the
 * ranking job needs is a single grouped aggregate over a time window, so
 * it never loads event rows (or their lazy properties) at all.
 */
@Repository
public interface ListingEventRepository extends JpaRepository<ListingEvent, Long> {

    /** Number of events of one type for one listing in the aggregation window. */
    interface EventCount {
        Long getPropertyId();

        String getEventType();

        long getEventCount();
    }

    /**
     * Counts events per (listing, type) since {@code since} in one query,
     * served by {@code idx_listing_events_created}. One statement for the
     * whole catalogue, so ranking never issues a query per listing (N+1).
     */
    @Query("""
            SELECT e.property.id AS propertyId, e.eventType AS eventType, COUNT(e) AS eventCount
            FROM ListingEvent e
            WHERE e.createdAt >= :since
            GROUP BY e.property.id, e.eventType
            """)
    List<EventCount> countByPropertyAndTypeSince(@Param("since") Instant since);

    /** One thing a user did with a listing, and where that listing is. */
    interface EngagementPoint {
        Double getLatitude();

        Double getLongitude();

        String getEventType();

        Instant getCreatedAt();
    }

    /**
     * A user's most recent actions on listings that have coordinates, newest
     * first, for working out which areas they are looking in. {@code types}
     * are {@link com.roost.model.ListingEventType} names; callers leave out
     * IMPRESSION, which says what was shown, not what the user wanted.
     * Listings without coordinates are skipped because they cannot place
     * the user anywhere.
     *
     * One joined projection, so reading a user's history never loads
     * listings one at a time (N+1). The caller bounds the result with
     * {@code pageable} (an unsorted one: the ORDER BY lives here).
     */
    @Query("""
            SELECT p.latitude AS latitude, p.longitude AS longitude,
                   e.eventType AS eventType, e.createdAt AS createdAt
            FROM ListingEvent e JOIN e.property p
            WHERE e.userId = :userId
              AND e.createdAt >= :since
              AND e.eventType IN :types
              AND p.latitude IS NOT NULL
              AND p.longitude IS NOT NULL
            ORDER BY e.createdAt DESC
            """)
    List<EngagementPoint> findEngagementPoints(@Param("userId") Long userId,
                                               @Param("since") Instant since,
                                               @Param("types") List<String> types,
                                               Pageable pageable);

    /**
     * The listings a user has had an IMPRESSION event for since {@code since},
     * each once, so a feed can show them less than listings the user has not
     * seen. Ids only: no listing is loaded. Served by the (user_id,
     * created_at) index.
     */
    @Query("""
            SELECT DISTINCT e.property.id
            FROM ListingEvent e
            WHERE e.userId = :userId
              AND e.eventType = 'IMPRESSION'
              AND e.createdAt >= :since
            """)
    List<Long> findImpressedPropertyIds(@Param("userId") Long userId, @Param("since") Instant since);
}
