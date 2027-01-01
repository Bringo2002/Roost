package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.User;
import com.roost.model.UserNotification;
import com.roost.repository.UserNotificationRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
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
    void aChatMessageIsWrittenInOneStatement() {
        inbox.record(user(), "Amina", "Sent you a message", Map.of("type", "chat", "senderId", "9"));

        verify(notifications).upsertChat(1L, "chat", "Amina", "Sent you a message", 9L, "chat:9");
        verifyNoMoreInteractions(notifications);
    }

    @Test
    void someoneElsesEntryIsNotFound() {
        when(notifications.findByIdAndUserId(5L, 1L)).thenReturn(Optional.empty());

        assertThrows(ApiException.class, () -> inbox.delete(1L, 5L));
    }
}
