package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.NotificationType;
import com.roost.model.User;
import com.roost.model.UserNotification;
import com.roost.repository.UserNotificationRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/** The stored list of a user's notifications, kept whether or not a push arrives. */
@Service
public class NotificationInboxService {

    static final Duration RETENTION = Duration.ofDays(90);
    private static final int DEFAULT_PAGE_SIZE = 30;
    private static final int MAX_PAGE_SIZE = 100;

    private final UserNotificationRepository notifications;

    public NotificationInboxService(UserNotificationRepository notifications) {
        this.notifications = notifications;
    }

    /**
     * Stores one notification. It runs in its own transaction, so a failure
     * here cannot spoil the action that raised it. A chat message updates the
     * existing entry for its sender instead of adding another.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void record(User recipient, String title, String body, Map<String, String> data) {
        if (recipient == null || recipient.getId() == null) return;
        String type = data.getOrDefault("type", "system");
        Long senderId = id(data, "senderId");
        String groupKey = NotificationType.CHAT.key().equals(type) && senderId != null
                ? UserNotification.chatGroupKey(senderId)
                : null;

        UserNotification entry = groupKey == null
                ? new UserNotification()
                : notifications.findByUserIdAndGroupKey(recipient.getId(), groupKey)
                        .orElseGet(UserNotification::new);
        entry.setUserId(recipient.getId());
        entry.setType(type);
        entry.setTitle(cut(title, 255));
        entry.setBody(cut(body, 1000));
        entry.setPropertyId(id(data, "propertyId"));
        entry.setSenderId(senderId);
        entry.setApplicationId(id(data, "applicationId"));
        entry.setGroupKey(groupKey);
        entry.setRead(false);
        entry.setCreatedAt(Instant.now());
        notifications.save(entry);
    }

    /** @return the user's notifications, newest first; out-of-range paging is clamped */
    public Page<UserNotification> list(Long userId, Integer page, Integer size) {
        int pageNumber = page == null ? 0 : Math.max(page, 0);
        int pageSize = size == null ? DEFAULT_PAGE_SIZE : Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        return notifications.findByUserId(userId, PageRequest.of(
                pageNumber, pageSize, Sort.by(Sort.Direction.DESC, "createdAt", "id")));
    }

    /** @return how many of the user's notifications are unread */
    public long unreadCount(Long userId) {
        return notifications.countByUserIdAndReadFalse(userId);
    }

    /** Marks one of the user's notifications as read. */
    @Transactional
    public void markRead(Long userId, Long notificationId) {
        owned(userId, notificationId).setRead(true);
    }

    /** Marks all of the user's notifications as read. */
    @Transactional
    public void markAllRead(Long userId) {
        notifications.markAllRead(userId);
    }

    /** Marks the entry for one sender's messages as read. */
    @Transactional
    public void markChatRead(Long userId, Long senderId) {
        notifications.markReadByGroupKey(userId, UserNotification.chatGroupKey(senderId));
    }

    /** Deletes one of the user's notifications. */
    @Transactional
    public void delete(Long userId, Long notificationId) {
        notifications.delete(owned(userId, notificationId));
    }

    /** Deletes all of the user's notifications. */
    @Transactional
    public void deleteAll(Long userId) {
        notifications.deleteByUserId(userId);
    }

    /** Drops entries older than {@link #RETENTION}, once a day. */
    @Scheduled(fixedDelay = 86_400_000, initialDelay = 600_000)
    @Transactional
    public void purgeExpired() {
        notifications.deleteByCreatedAtBefore(Instant.now().minus(RETENTION));
    }

    private UserNotification owned(Long userId, Long notificationId) {
        return notifications.findByIdAndUserId(notificationId, userId)
                .orElseThrow(() -> ApiException.notFound("Notification not found"));
    }

    private static Long id(Map<String, String> data, String key) {
        String value = data.get(key);
        return value != null && value.matches("\\d{1,18}") ? Long.valueOf(value) : null;
    }

    private static String cut(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max);
    }
}
