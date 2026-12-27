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

    Optional<UserNotification> findByUserIdAndGroupKey(Long userId, String groupKey);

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

    void deleteByUserId(Long userId);

    void deleteByGroupKey(String groupKey);

    void deleteByApplicationIdIn(List<Long> applicationIds);

    void deleteByCreatedAtBefore(Instant cutoff);
}
