package com.roost.service;

import com.roost.model.NotificationType;
import com.roost.model.Property;
import com.roost.repository.PropertyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Implements the brief's availability-confirmation flow: every 7 days, a
 * landlord is asked (via push) whether a listing is still available; if
 * they don't respond (confirm, or mark rented) within roughly 24 hours,
 * the listing is hidden. Runs once daily, so the actual grace window is
 * 24-48h depending on where a listing falls relative to the 9AM run --
 * generous rather than punitive is the right default here.
 */
@Service
public class AvailabilityScheduledTask {

    private static final Logger log = LoggerFactory.getLogger(AvailabilityScheduledTask.class);
    private final PropertyRepository propertyRepository;
    private final FirebasePushService firebasePushService;

    public AvailabilityScheduledTask(PropertyRepository propertyRepository, FirebasePushService firebasePushService) {
        this.propertyRepository = propertyRepository;
        this.firebasePushService = firebasePushService;
    }

    @Scheduled(cron = "0 0 9 * * *") // 9 AM daily
    @Transactional
    public void checkExpiredListings() {
        sendReminders();
        expireUnconfirmed();
    }

    private void sendReminders() {
        LocalDateTime sevenDaysAgo = LocalDateTime.now().minusDays(7);
        List<Property> due = propertyRepository.findByStatusAndAvailableTrueAndRemindedAtIsNullAndLastConfirmedAtBefore(
                "PUBLISHED", sevenDaysAgo);

        int sent = 0;
        for (Property p : due) {
            try {
                p.setRemindedAt(LocalDateTime.now());
                if (p.getOwner() != null) {
                    firebasePushService.sendToUser(
                            p.getOwner(),
                            "Quick check-in",
                            "Just checking \u2014 is " + (p.getTitle() != null ? p.getTitle() : "your listing") + " still available? Tap to confirm or mark it as rented so tenants see the latest.",
                            Map.of("type", NotificationType.AVAILABILITY_CHECK.key(), "propertyId", String.valueOf(p.getId()))
                    );
                }
                sent++;
            } catch (Exception e) {
                log.error("availability.reminder.failed propertyId={}", p.getId(), e);
            }
        }
        if (!due.isEmpty()) {
            propertyRepository.saveAll(due);
            log.info("availability.reminders sent={} total={}", sent, due.size());
        }
    }

    private void expireUnconfirmed() {
        LocalDateTime gracePeriodEnd = LocalDateTime.now().minusHours(24);
        List<Property> expired = propertyRepository.findByStatusAndAvailableTrueAndRemindedAtIsNotNullAndRemindedAtBefore(
                "PUBLISHED", gracePeriodEnd);

        for (Property p : expired) {
            try {
                // remindedAt stays set: it marks a listing we paused, which
                // the owner may still confirm, apart from one they took down.
                p.setAvailable(false);
                if (p.getOwner() != null) {
                    String name = (p.getTitle() != null && !p.getTitle().isBlank())
                            ? p.getTitle() : "Your listing";
                    firebasePushService.sendToUser(
                            p.getOwner(),
                            "Listing paused",
                            "We didn't hear back about " + name + ", so we've paused it for now. Whenever you're ready, just hop back in and confirm it's still available — it'll go live again right away.",
                            Map.of("type", NotificationType.AVAILABILITY_EXPIRED.key(), "propertyId", String.valueOf(p.getId()))
                    );
                }
            } catch (Exception e) {
                log.error("availability.expiry.failed propertyId={}", p.getId(), e);
            }
        }
        if (!expired.isEmpty()) {
            propertyRepository.saveAll(expired);
            log.info("availability.expired count={}", expired.size());
        }
    }
}
