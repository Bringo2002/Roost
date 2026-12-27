package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.User;
import com.roost.model.UserNotification;
import com.roost.repository.UserNotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationInboxServiceTest {

    @Mock private UserNotificationRepository notifications;
    @InjectMocks private NotificationInboxService inbox;

    private static User user() {
        User user = new User();
        user.setId(1L);
        return user;
    }

    @Test
    void aSecondMessageFromOneSenderReusesTheirEntry() {
        UserNotification existing = new UserNotification();
        existing.setRead(true);
        when(notifications.findByUserIdAndGroupKey(1L, "chat:9")).thenReturn(Optional.of(existing));

        inbox.record(user(), "Amina", "Sent you a message", Map.of("type", "chat", "senderId", "9"));

        ArgumentCaptor<UserNotification> saved = ArgumentCaptor.forClass(UserNotification.class);
        verify(notifications).save(saved.capture());
        assertSame(existing, saved.getValue());
        assertFalse(saved.getValue().isRead());
    }

    @Test
    void someoneElsesEntryIsNotFound() {
        when(notifications.findByIdAndUserId(5L, 1L)).thenReturn(Optional.empty());

        assertThrows(ApiException.class, () -> inbox.delete(1L, 5L));
    }
}
