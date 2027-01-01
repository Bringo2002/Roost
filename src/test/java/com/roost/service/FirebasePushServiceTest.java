package com.roost.service;

import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.model.UserDeviceToken;
import com.roost.repository.UserDeviceTokenRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.function.Consumer;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Unit tests for {@link FirebasePushService}. Uses a mock {@link FcmSender}
 * so no live Firebase project is needed. Each test creates the service via
 * the package-private constructor that lets us control the {@code configured}
 * flag directly.
 */
@ExtendWith(MockitoExtension.class)
class FirebasePushServiceTest {

    @Mock private UserDeviceTokenRepository devices;
    @Mock private FcmSender fcmSender;
    @Mock private NotificationInboxService inbox;

    private FirebasePushService service;
    private User recipient;

    @BeforeEach
    void setUp() {
        // configured=true so sends are attempted by default
        service = new FirebasePushService(devices, fcmSender, inbox, true);

        recipient = new User();
        recipient.setId(1L);
        recipient.setName("Test User");
        recipient.setRole(Role.TENANT);
        recipient.setEnabled(true);
        UserDeviceToken only = device("valid-fcm-token");
        org.mockito.Mockito.lenient().when(devices.findByUserId(1L)).thenReturn(java.util.List.of(only));
    }

    @Test
    @DisplayName("a recipient with no device token still gets the notification stored")
    void storedWithoutToken() {
        org.mockito.Mockito.lenient().when(devices.findByUserId(1L)).thenReturn(java.util.List.of());

        service.sendToUser(recipient, "Title", "Body", Map.of("type", "chat"));

        verify(inbox).record(recipient, "Title", "Body", Map.of("type", "chat"));
        verifyNoInteractions(fcmSender);
    }

    // ── No-op guards ────────────────────────────────────────────────

    @Test
    @DisplayName("unconfigured service is a complete no-op")
    void unconfiguredIsNoOp() {
        FirebasePushService unconfigured = new FirebasePushService(devices, fcmSender, inbox, false);

        unconfigured.sendToUser(recipient, "Title", "Body", Map.of("type", "chat"));

        verifyNoInteractions(fcmSender);
    }

    @Test
    @DisplayName("null recipient is a no-op")
    void nullRecipientIsNoOp() {
        service.sendToUser(null, "Title", "Body", Map.of("type", "chat"));

        verifyNoInteractions(fcmSender);
    }

    @Test
    @DisplayName("null device token is a no-op")
    void nullTokenIsNoOp() {
        org.mockito.Mockito.lenient().when(devices.findByUserId(1L)).thenReturn(java.util.List.of());

        service.sendToUser(recipient, "Title", "Body", Map.of("type", "chat"));

        verifyNoInteractions(fcmSender);
    }

    private static UserDeviceToken device(String token) {
        UserDeviceToken device = org.mockito.Mockito.mock(UserDeviceToken.class);
        org.mockito.Mockito.lenient().when(device.getToken()).thenReturn(token);
        return device;
    }

    @Test
    @DisplayName("every device on the account is sent the push")
    void sendsToEveryDevice() {
        java.util.List<UserDeviceToken> two = java.util.List.of(device("phone"), device("tablet"));
        when(devices.findByUserId(1L)).thenReturn(two);

        service.sendToUser(recipient, "Hello", "World", Map.of("type", "chat"));

        verify(fcmSender, org.mockito.Mockito.times(2))
                .sendAsync(any(Message.class), any(Runnable.class), any());
    }

    // ── Happy path ──────────────────────────────────────────────────

    @Test
    @DisplayName("valid send delegates to FcmSender")
    void validSendDelegatesToFcmSender() {
        service.sendToUser(recipient, "Hello", "World", Map.of("type", "chat"));

        verify(fcmSender).sendAsync(any(Message.class), any(Runnable.class), any());
    }

    @Test
    @DisplayName("sendToUser convenience method delegates to 4-arg version")
    void convenienceMethodDelegates() {
        service.sendToUser(recipient, "Hello", "World");

        verify(fcmSender).sendAsync(any(Message.class), any(Runnable.class), any());
    }

    // ── Rate limiting ───────────────────────────────────────────────

    @Test
    @DisplayName("rate limiting: a push over the minute's limit is dropped")
    void rateLimitDropsExcessPushes() {
        // Send MAX_PUSHES_PER_MINUTE pushes — all should go through
        for (int i = 0; i < FirebasePushService.MAX_PUSHES_PER_MINUTE; i++) {
            service.sendToUser(recipient, "Title", "Body " + i, Map.of("type", "chat"));
        }

        // The next one should be throttled
        service.sendToUser(recipient, "Title", "Body overflow", Map.of("type", "chat"));

        // FcmSender should have been called exactly MAX times, not MAX+1
        verify(fcmSender, org.mockito.Mockito.times(FirebasePushService.MAX_PUSHES_PER_MINUTE))
                .sendAsync(any(Message.class), any(Runnable.class), any());
    }

    @Test
    @DisplayName("rate limit resets after resetPushCounters()")
    void rateLimitResetsAfterClear() {
        // Exhaust the limit
        for (int i = 0; i < FirebasePushService.MAX_PUSHES_PER_MINUTE; i++) {
            service.sendToUser(recipient, "Title", "Body " + i, Map.of("type", "chat"));
        }

        // Reset counters (simulates the @Scheduled 60s tick)
        service.resetPushCounters();

        // Should be able to send again
        service.sendToUser(recipient, "Title", "After reset", Map.of("type", "chat"));

        verify(fcmSender, org.mockito.Mockito.times(FirebasePushService.MAX_PUSHES_PER_MINUTE + 1))
                .sendAsync(any(Message.class), any(Runnable.class), any());
    }

    // ── Stale token eviction ────────────────────────────────────────

    @Test
    @DisplayName("UNREGISTERED removes only that device")
    void unregisteredErrorEvictsToken() {
        service.evictStaleToken(1L, "old", mockFcmException(MessagingErrorCode.UNREGISTERED));

        verify(devices).removeToken("old");
    }

    @Test
    @DisplayName("other failures keep the token")
    void otherErrorsKeepToken() {
        service.evictStaleToken(1L, "t", mockFcmException(MessagingErrorCode.INVALID_ARGUMENT));
        service.evictStaleToken(1L, "t", mockFcmException(MessagingErrorCode.UNAVAILABLE));
        service.evictStaleToken(1L, "t", new RuntimeException("network timeout"));

        verify(devices, never()).removeToken(any());
    }

    /**
     * Creates a FirebaseMessagingException with the given error code via
     * reflection, since the constructors and factory methods are not public.
     */
    private static FirebaseMessagingException mockFcmException(MessagingErrorCode code) {
        try {
            // Use the private 5-arg constructor:
            // FirebaseMessagingException(ErrorCode, String, Throwable, IncomingHttpResponse, MessagingErrorCode)
            var constructor = FirebaseMessagingException.class.getDeclaredConstructor(
                    com.google.firebase.ErrorCode.class,
                    String.class,
                    Throwable.class,
                    com.google.firebase.IncomingHttpResponse.class,
                    MessagingErrorCode.class
            );
            constructor.setAccessible(true);
            com.google.firebase.ErrorCode errorCode = switch (code) {
                case UNREGISTERED -> com.google.firebase.ErrorCode.NOT_FOUND;
                case INVALID_ARGUMENT -> com.google.firebase.ErrorCode.INVALID_ARGUMENT;
                case UNAVAILABLE -> com.google.firebase.ErrorCode.UNAVAILABLE;
                default -> com.google.firebase.ErrorCode.INTERNAL;
            };
            return constructor.newInstance(errorCode, "mock error", null, null, code);
        } catch (Exception e) {
            throw new RuntimeException("Failed to create mock FirebaseMessagingException", e);
        }
    }
}
