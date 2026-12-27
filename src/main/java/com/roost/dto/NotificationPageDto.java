package com.roost.dto;

import com.roost.model.UserNotification;
import org.springframework.data.domain.Page;

import java.util.List;

/** A page of notifications, with the unread total across all pages. */
public record NotificationPageDto(List<NotificationDto> items, int page, int size,
                                  long totalElements, int totalPages, long unreadCount) {

    /**
     * @param result      a page of stored entries
     * @param unreadCount unread entries across all pages
     * @return the page as the app reads it
     */
    public static NotificationPageDto from(Page<UserNotification> result, long unreadCount) {
        return new NotificationPageDto(
                result.getContent().stream().map(NotificationDto::from).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(),
                result.getTotalPages(), unreadCount);
    }
}
