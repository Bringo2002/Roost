package com.roost.dto;

import com.roost.model.UserNotification;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** One notification as the app reads it; {@code data} matches the push payload. */
public record NotificationDto(Long id, String type, String title, String body,
                              Map<String, String> data, boolean read, Instant createdAt) {

    /**
     * @param entry a stored notification
     * @return the entry as the app reads it
     */
    public static NotificationDto from(UserNotification entry) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("type", entry.getType());
        put(data, "propertyId", entry.getPropertyId());
        put(data, "senderId", entry.getSenderId());
        put(data, "applicationId", entry.getApplicationId());
        return new NotificationDto(entry.getId(), entry.getType(), entry.getTitle(),
                entry.getBody(), data, entry.isRead(), entry.getCreatedAt());
    }

    private static void put(Map<String, String> data, String key, Long value) {
        if (value != null) data.put(key, value.toString());
    }
}
