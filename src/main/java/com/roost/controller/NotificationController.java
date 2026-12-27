package com.roost.controller;

import com.roost.dto.NotificationPageDto;
import com.roost.model.User;
import com.roost.service.NotificationInboxService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's notification list. */
@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationInboxService inbox;

    public NotificationController(NotificationInboxService inbox) {
        this.inbox = inbox;
    }

    /** Returns a page of the caller's notifications, newest first. */
    @GetMapping
    public ResponseEntity<NotificationPageDto> list(@AuthenticationPrincipal User user,
                                                    @RequestParam(required = false) Integer page,
                                                    @RequestParam(required = false) Integer size) {
        if (user == null) return ResponseEntity.status(401).build();
        return ResponseEntity.ok(NotificationPageDto.from(
                inbox.list(user.getId(), page, size), inbox.unreadCount(user.getId())));
    }

    /** Marks one notification as read. */
    @PostMapping("/{id}/read")
    public ResponseEntity<Void> markRead(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        inbox.markRead(user.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Marks every notification as read. */
    @PostMapping("/read-all")
    public ResponseEntity<Void> markAllRead(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        inbox.markAllRead(user.getId());
        return ResponseEntity.noContent().build();
    }

    /** Deletes one notification. */
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal User user, @PathVariable Long id) {
        if (user == null) return ResponseEntity.status(401).build();
        inbox.delete(user.getId(), id);
        return ResponseEntity.noContent().build();
    }

    /** Deletes every notification. */
    @DeleteMapping
    public ResponseEntity<Void> deleteAll(@AuthenticationPrincipal User user) {
        if (user == null) return ResponseEntity.status(401).build();
        inbox.deleteAll(user.getId());
        return ResponseEntity.noContent().build();
    }
}
