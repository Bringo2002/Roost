package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.model.NotificationType;
import com.roost.model.Property;
import com.roost.model.User;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The audited admin actions on a listing. Each one runs the existing
 * {@link PropertyService} operation and records it in the audit log inside the
 * same transaction, so the change and its entry commit or roll back together.
 *
 * <p>The "before" state is copied <em>before</em> the operation runs: Hibernate
 * changes the very same {@link Property} instance that comes back, so reading
 * it afterwards would show the new state twice.
 *
 * <p>The owner notifications are still sent by {@link PropertyService}, inside
 * the transaction and before the entry is written. If the entry then fails, the
 * change rolls back but a notification may already be out. Moving those to
 * after the commit is a separate change to {@link PropertyService}.
 */
@Service
@Transactional
public class AdminListingService {

    private final PropertyService propertyService;
    private final AdminAuditService auditService;

    private final FirebasePushService pushService;

    public AdminListingService(PropertyService propertyService, AdminAuditService auditService,
                               FirebasePushService pushService) {
        this.pushService = pushService;
        this.propertyService = propertyService;
        this.auditService = auditService;
    }

    /**
     * Accepts a listing's documents as genuine.
     *
     * @param admin the admin acting
     * @param id the listing
     * @return the updated listing
     * @throws ApiException if the listing does not exist or has no documents to accept
     */
    public Property acceptDocuments(User admin, Long id) {
        Map<String, Object> before = documentState(propertyService.getPropertyById(id));
        Property updated = propertyService.acceptDocuments(id);
        auditService.record(admin, AdminAction.DOCUMENTS_ACCEPTED, id, null, before, documentState(updated));
        return updated;
    }

    /**
     * Marks a listing's photos as reviewed and genuine.
     *
     * @param admin the admin acting
     * @param id the listing
     * @return the updated listing
     * @throws ApiException if the listing does not exist
     */
    public Property approvePhotos(User admin, Long id) {
        Map<String, Object> before = photoState(propertyService.getPropertyById(id));
        Property updated = propertyService.approvePhotos(id);
        auditService.record(admin, AdminAction.PHOTOS_APPROVED, id, null, before, photoState(updated));
        return updated;
    }

    /**
     * Rejects a listing's photos. The reason is kept on the listing for the
     * owner and in the audit entry.
     *
     * @param admin the admin acting
     * @param id the listing
     * @param reason why, or null; at most {@link AdminAuditLog#REASON_MAX_LENGTH} characters
     * @return the updated listing
     * @throws ApiException 400 if the reason is too long, 404 if the listing does not exist
     */
    public Property rejectPhotos(User admin, Long id, String reason) {
        requireReasonFits(reason);
        Map<String, Object> before = photoRejectionState(propertyService.getPropertyById(id));
        Property updated = propertyService.rejectPhotos(id, reason);
        auditService.record(admin, AdminAction.PHOTOS_REJECTED, id, reason, before, photoRejectionState(updated));
        return updated;
    }

    /**
     * Pauses a listing for review and marks its reports as reviewed.
     *
     * @param admin the admin acting
     * @param id the listing
     * @return the updated listing
     * @throws ApiException if the listing does not exist
     */
    public Property hideListing(User admin, Long id) {
        Map<String, Object> before = reviewState(propertyService.getPropertyById(id));
        Property updated = propertyService.hideListing(id);
        auditService.record(admin, AdminAction.LISTING_HIDDEN, id, null, before, reviewState(updated));
        return updated;
    }

    /**
     * Marks a listing's reports as reviewed without changing the listing.
     *
     * @param admin the admin acting
     * @param id the listing
     * @return the updated listing
     * @throws ApiException if the listing does not exist
     */
    public Property dismissReports(User admin, Long id) {
        Map<String, Object> before = reviewState(propertyService.getPropertyById(id));
        Property updated = propertyService.dismissReports(id);
        auditService.record(admin, AdminAction.LISTING_REPORTS_DISMISSED, id, null, before, reviewState(updated));
        return updated;
    }

    /**
     * Decides a reported listing: restore it or keep it hidden. Restoring a
     * listing that no longer meets the publication rules sends it back to
     * draft, and the audit entry says which of the three outcomes happened.
     *
     * @param admin the admin acting
     * @param id the listing
     * @param restore true to restore it, false to keep it hidden
     * @return the updated listing
     * @throws ApiException if the listing does not exist
     */
    public Property resolveReportedListing(User admin, Long id, boolean restore) {
        Map<String, Object> before = reviewState(propertyService.getPropertyById(id));
        Property updated = propertyService.resolveReportedListing(id, restore);
        AdminAction action = !restore
                ? AdminAction.LISTING_KEPT_HIDDEN
                : "PUBLISHED".equals(updated.getStatus())
                        ? AdminAction.LISTING_RESTORED
                        : AdminAction.LISTING_RETURNED_TO_DRAFT;
        auditService.record(admin, action, id, null, before, reviewState(updated));
        return updated;
    }

    /**
     * Deletes a listing for good, along with its reviews, reports, community
     * checks and applications. The listing is copied into the audit entry first,
     * because the row it describes will no longer exist: the entry's
     * {@code before} state is the only record of what was removed.
     *
     * <p>If the entry cannot be written the whole deletion rolls back.
     *
     * @param admin the admin acting
     * @param id the listing
     * @param reason why, or null; at most {@link AdminAuditLog#REASON_MAX_LENGTH} characters
     * @throws ApiException 400 if the reason is too long, 404 if the listing does not exist
     */
    public void deleteListing(User admin, Long id, String reason) {
        requireReasonFits(reason);
        Property listing = propertyService.getPropertyById(id);
        Map<String, Object> snapshot = listingSnapshot(listing);
        propertyService.deleteProperty(id);
        auditService.record(admin, AdminAction.LISTING_DELETED, id, reason, snapshot, null);
        // Last, so a deletion that rolls back above tells nobody.
        String why = reason == null || reason.isBlank() ? "" : " Reason: " + reason.trim();
        pushService.sendToUser(listing.getOwner(), "Listing removed",
                "Your listing \"" + listing.getTitle() + "\" was removed by our team." + why,
                Map.of("type", NotificationType.LISTING_REMOVED.key()));
    }

    /** Checked before anything changes, so a reason the log cannot hold fails cleanly instead of mid-action. */
    private static void requireReasonFits(String reason) {
        if (reason != null && reason.length() > AdminAuditLog.REASON_MAX_LENGTH) {
            throw ApiException.badRequest(
                    "The reason must be at most " + AdminAuditLog.REASON_MAX_LENGTH + " characters.");
        }
    }

    private static Map<String, Object> listingSnapshot(Property p) {
        return state("id", p.getId(), "title", p.getTitle(), "buildingName", p.getBuildingName(),
                "location", p.getLocation(), "status", p.getStatus(),
                "ownerId", p.getOwner() == null ? null : p.getOwner().getId(),
                "price", p.getPrice(), "bedrooms", p.getBedrooms(), "type", p.getType(),
                "available", p.isAvailable(), "verified", p.isVerified());
    }

    private static Map<String, Object> documentState(Property p) {
        return state("documentVerified", p.getDocumentVerified(), "verified", p.isVerified());
    }

    private static Map<String, Object> photoState(Property p) {
        return state("photoApproved", p.isPhotoApproved(), "photoRejected", p.isPhotoRejected(),
                "verified", p.isVerified());
    }

    private static Map<String, Object> photoRejectionState(Property p) {
        return state("photoApproved", p.isPhotoApproved(), "photoRejected", p.isPhotoRejected(),
                "photoRejectionReason", p.getPhotoRejectionReason(), "verified", p.isVerified());
    }

    private static Map<String, Object> reviewState(Property p) {
        return state("status", p.getStatus(), "reportsReviewedAt", time(p.getReportsReviewedAt()));
    }

    /** A snapshot map. Not {@code Map.of}, which refuses the null values a field can hold. */
    private static Map<String, Object> state(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    /** As text: the audit log's JSON writer has no date and time support. */
    private static String time(LocalDateTime value) {
        return value == null ? null : value.toString();
    }
}
