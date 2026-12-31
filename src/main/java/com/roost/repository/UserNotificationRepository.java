package com.roost.repository;

import com.roost.model.UserNotification;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Stored notifications. Reads are always scoped to their owner. */
public interface UserNotificationRepository extends JpaRepository<UserNotification, Long> {

    Page<UserNotification> findByUserId(Long userId, Pageable pageable);

    Optional<UserNotification> findByIdAndUserId(Long id, Long userId);

    long countByUserIdAndReadFalse(Long userId);

    /** Marks everything belonging to one user as read. */
    @Modifying
    @Query("UPDATE UserNotification n SET n.read = true WHERE n.userId = :userId AND n.read = false")
    int markAllRead(@Param("userId") Long userId);

    /** Marks one user's entry under a group key as read. */
    @Modifying
    @Query("UPDATE UserNotification n SET n.read = true "
            + "WHERE n.userId = :userId AND n.groupKey = :groupKey AND n.read = false")
    int markReadByGroupKey(@Param("userId") Long userId, @Param("groupKey") String groupKey);

    /**
     * Adds a conversation's entry, or refreshes the one it has. One statement,
     * so two messages arriving together cannot collide.
     */
    @Modifying
    @Query(value = """
            INSERT INTO user_notifications
                (user_id, type, title, body, sender_id, group_key, is_read, created_at)
            VALUES (:userId, :type, :title, :body, :senderId, :groupKey, FALSE, now())
            ON CONFLICT (user_id, group_key) DO UPDATE SET
                title = EXCLUDED.title, body = EXCLUDED.body,
                is_read = FALSE, created_at = EXCLUDED.created_at
            """, nativeQuery = true)
    void upsertChat(@Param("userId") Long userId, @Param("type") String type,
                    @Param("title") String title, @Param("body") String body,
                    @Param("senderId") Long senderId, @Param("groupKey") String groupKey);

    void deleteByUserId(Long userId);

    void deleteByGroupKey(String groupKey);

    void deleteByApplicationIdIn(List<Long> applicationIds);

    void deleteByCreatedAtBefore(Instant cutoff);
}
