package com.roost.service;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.Message;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.Notification;
import com.roost.model.User;
import com.roost.model.UserDeviceToken;
import com.roost.repository.UserDeviceTokenRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.DependsOn;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Sends push notifications to users' registered devices via Firebase
 * Cloud Messaging. Configured via the FIREBASE_SERVICE_ACCOUNT_JSON env
 * var (the full contents of a Firebase service account key file, from
 * Firebase Console -> Project Settings -> Service Accounts). If unset,
 * the service stays inert (like R2StorageService before it) rather than
 * failing app startup or breaking the action that triggered a push --
 * sending a chat message must always succeed even if the resulting
 * notification can't be delivered.
 *
 * For end-to-end encrypted chat specifically: the server never has the
 * keys to read message content, so pushes sent from here must stay
 * generic ("New message from X") -- never plaintext message content.
 */
@Service
@DependsOn("firebaseConfig")
public class FirebasePushService {

    private static final Logger log = LoggerFactory.getLogger(FirebasePushService.class);

    /** FCM error codes that mean the token is permanently invalid. */
    static final Set<MessagingErrorCode> EVICTABLE_ERRORS = Set.of(
            // Not INVALID_ARGUMENT: a bad message raises that too.
            MessagingErrorCode.UNREGISTERED
    );

    /** Max pushes per user per minute before throttling kicks in. */
    static final int MAX_PUSHES_PER_MINUTE = 60;

    /** Per-user send counters, reset every 60s by {@link #resetPushCounters()}. */
    private final ConcurrentHashMap<Long, AtomicInteger> pushCounters = new ConcurrentHashMap<>();

    private final boolean configured;
    private final UserDeviceTokenRepository devices;
    private final FcmSender fcmSender;
    private final NotificationInboxService inbox;

    @Autowired
    public FirebasePushService(UserDeviceTokenRepository devices, FcmSender fcmSender,
                               NotificationInboxService inbox) {
        this.inbox = inbox;
        this.devices = devices;
        this.fcmSender = fcmSender;
        this.configured = !FirebaseApp.getApps().isEmpty();
        if (!configured) {
            log.warn("Firebase push disabled: FirebaseApp not initialized");
        }
    }

    /**
     * Package-private constructor for unit tests that need to control the
     * configured flag without a live FirebaseApp.
     */
    FirebasePushService(UserDeviceTokenRepository devices, FcmSender fcmSender,
                        NotificationInboxService inbox, boolean configured) {
        this.inbox = inbox;
        this.devices = devices;
        this.fcmSender = fcmSender;
        this.configured = configured;
    }

    /** True once a valid service account credential has been loaded. */
    public boolean isConfigured() {
        return configured;
    }

    /** Sends a plain title/body push with no extra data payload. */
    public void sendToUser(User recipient, String title, String body) {
        sendToUser(recipient, title, body, Map.of());
    }

    /**
     * Stores the notification in [recipient]'s list, then pushes it to their
     * registered devices, if any. Fire-and-forget: uses sendAsync() rather than send() so the
     * caller (e.g. the chat message HTTP handler) never blocks on a
     * round trip to FCM's servers. Never throws -- a delivery failure
     * (stale token, network issue, unconfigured service) is logged and
     * swallowed so it can never break the calling code path.
     */
    public void sendToUser(User recipient, String title, String body, Map<String, String> data) {
        if (recipient == null) return;
        record(recipient, title, body, data);
        if (!configured) return;
        List<UserDeviceToken> targets = devices.findByUserId(recipient.getId());
        if (targets.isEmpty()) return;

        // Per-user rate limit: drop excess pushes rather than flooding a device.
        AtomicInteger counter = pushCounters.computeIfAbsent(recipient.getId(), k -> new AtomicInteger(0));
        if (counter.incrementAndGet() > MAX_PUSHES_PER_MINUTE) {
            log.warn("push.throttled userId={} count={}", recipient.getId(), counter.get());
            return;
        }

        for (UserDeviceToken target : targets) {
            send(recipient.getId(), target.getToken(), title, body, data);
        }
    }

    private void send(Long userId, String token, String title, String body, Map<String, String> data) {
        Message message = Message.builder()
                .setToken(token)
                .setNotification(Notification.builder().setTitle(title).setBody(body).build())
                .putAllData(data)
                .build();

        fcmSender.sendAsync(
                message,
                () -> log.info("push.sent userId={} type={}", userId,
                        data.getOrDefault("type", "unknown")),
                t -> {
                    log.warn("push.failed userId={} type={} error={}", userId,
                            data.getOrDefault("type", "unknown"), t.getMessage());
                    evictStaleToken(userId, token, t);
                }
        );
    }

    private void record(User recipient, String title, String body, Map<String, String> data) {
        try {
            inbox.record(recipient, title, body, data);
        } catch (Exception e) {
            log.warn("notification.record.failed userId={} type={} error={}", recipient.getId(),
                    data.getOrDefault("type", "unknown"), e.getClass().getSimpleName());
        }
    }

    /**
     * Forgets a token FCM says is gone (app uninstalled, token rotated). Only
     * that row is removed; the user's next app launch registers a new one.
     */
    void evictStaleToken(Long userId, String token, Throwable t) {
        if (!(t instanceof FirebaseMessagingException fme)) return;
        if (!EVICTABLE_ERRORS.contains(fme.getMessagingErrorCode())) return;
        try {
            devices.removeToken(token);
            log.info("push.token.evicted userId={} reason={}", userId, fme.getMessagingErrorCode());
        } catch (Exception e) {
            log.warn("push.token.eviction.failed userId={}", userId, e);
        }
    }

    /** Resets per-user push counters every 60 seconds. */
    @Scheduled(fixedRate = 60_000)
    void resetPushCounters() {
        pushCounters.clear();
    }
}
