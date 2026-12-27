package com.roost.controller;

import com.roost.model.User;
import com.roost.service.NotificationInboxService;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class NotificationControllerTest {

    private final NotificationInboxService inbox = mock(NotificationInboxService.class);
    private final NotificationController controller = new NotificationController(inbox);

    @Test
    void anonymousCallersAreRefused() {
        assertEquals(401, controller.list(null, null, null).getStatusCode().value());
        assertEquals(401, controller.deleteAll(null).getStatusCode().value());
        verifyNoInteractions(inbox);
    }

    @Test
    void actionsUseTheCallersOwnId() {
        User user = new User();
        user.setId(4L);

        controller.markRead(user, 8L);

        verify(inbox).markRead(4L, 8L);
    }
}
