package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.model.AdminAuditLog;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for the audited listing actions. The mocked {@link PropertyService}
 * changes the very same {@link Property} instance it was asked about, as
 * Hibernate does, so a test only passes if the "before" state was copied before
 * the change and not read afterwards.
 */
class AdminListingServiceTest {

    private static final LocalDateTime REVIEWED_AT = LocalDateTime.of(2026, 12, 5, 10, 30);

    private PropertyService propertyService;
    private AdminAuditService auditService;
    private AdminListingService service;
    private User admin;
    private Property property;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        auditService = mock(AdminAuditService.class);
        service = new AdminListingService(propertyService, auditService,
                org.mockito.Mockito.mock(com.roost.service.FirebasePushService.class));

        admin = new User();
        admin.setId(99L);
        admin.setEmail("admin@example.com");
        admin.setRole(Role.ADMIN);

        property = new Property();
        property.setId(100L);
        property.setStatus("PUBLISHED");
        property.setDocumentVerified(false);
        property.setPhotoApproved(false);
        property.setPhotoRejected(false);
        property.setVerified(false);

        when(propertyService.getPropertyById(100L)).thenReturn(property);
    }

    private static Map<String, Object> state(Object... keysAndValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keysAndValues.length; i += 2) {
            map.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return map;
    }

    @Test
    @DisplayName("accepting documents records DOCUMENTS_ACCEPTED with the verification state before and after")
    void recordsAcceptedDocuments() {
        when(propertyService.acceptDocuments(100L)).thenAnswer(call -> {
            property.setDocumentVerified(true);
            property.setVerified(true);
            return property;
        });

        Property result = service.acceptDocuments(admin, 100L);

        assertSame(property, result);
        verify(auditService).record(eq(admin), eq(AdminAction.DOCUMENTS_ACCEPTED), eq(100L), isNull(),
                eq(state("documentVerified", false, "verified", false)),
                eq(state("documentVerified", true, "verified", true)));
    }

    @Test
    @DisplayName("a refused document acceptance records nothing")
    void refusedAcceptanceIsNotRecorded() {
        when(propertyService.acceptDocuments(100L))
                .thenThrow(ApiException.badRequest("This listing has no documents to accept."));

        assertThrows(ApiException.class, () -> service.acceptDocuments(admin, 100L));

        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("approving photos records PHOTOS_APPROVED with the photo state before and after")
    void recordsApprovedPhotos() {
        property.setPhotoRejected(true);
        when(propertyService.approvePhotos(100L)).thenAnswer(call -> {
            property.setPhotoApproved(true);
            property.setVerified(true);
            return property;
        });

        service.approvePhotos(admin, 100L);

        verify(auditService).record(eq(admin), eq(AdminAction.PHOTOS_APPROVED), eq(100L), isNull(),
                eq(state("photoApproved", false, "photoRejected", true, "verified", false)),
                eq(state("photoApproved", true, "photoRejected", true, "verified", true)));
    }

    @Test
    @DisplayName("rejecting photos records PHOTOS_REJECTED with the reason and the state before and after")
    void recordsRejectedPhotos() {
        when(propertyService.rejectPhotos(100L, "blurry")).thenAnswer(call -> {
            property.setPhotoApproved(false);
            property.setPhotoRejected(true);
            property.setPhotoRejectionReason("blurry");
            return property;
        });

        service.rejectPhotos(admin, 100L, "blurry");

        verify(auditService).record(eq(admin), eq(AdminAction.PHOTOS_REJECTED), eq(100L), eq("blurry"),
                eq(state("photoApproved", false, "photoRejected", false, "photoRejectionReason", null, "verified", false)),
                eq(state("photoApproved", false, "photoRejected", true, "photoRejectionReason", "blurry", "verified", false)));
    }

    @Test
    @DisplayName("a rejection reason longer than the log holds is a 400, before anything changes")
    void overlongRejectionReasonIsRefusedUpFront() {
        String reason = "x".repeat(AdminAuditLog.REASON_MAX_LENGTH + 1);

        ApiException error = assertThrows(ApiException.class, () -> service.rejectPhotos(admin, 100L, reason));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        verify(propertyService, never()).rejectPhotos(any(), any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("hiding a listing records LISTING_HIDDEN with the status and review time before and after")
    void recordsAHide() {
        when(propertyService.hideListing(100L)).thenAnswer(call -> {
            property.setStatus("UNDER_REVIEW");
            property.setReportsReviewedAt(REVIEWED_AT);
            return property;
        });

        service.hideListing(admin, 100L);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_HIDDEN), eq(100L), isNull(),
                eq(state("status", "PUBLISHED", "reportsReviewedAt", null)),
                eq(state("status", "UNDER_REVIEW", "reportsReviewedAt", "2026-12-05T10:30")));
    }

    @Test
    @DisplayName("dismissing reports records LISTING_REPORTS_DISMISSED")
    void recordsDismissedReports() {
        when(propertyService.dismissReports(100L)).thenAnswer(call -> {
            property.setReportsReviewedAt(REVIEWED_AT);
            return property;
        });

        service.dismissReports(admin, 100L);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_REPORTS_DISMISSED), eq(100L), isNull(),
                eq(state("status", "PUBLISHED", "reportsReviewedAt", null)),
                eq(state("status", "PUBLISHED", "reportsReviewedAt", "2026-12-05T10:30")));
    }

    @Test
    @DisplayName("restoring a listing that goes live records LISTING_RESTORED")
    void recordsARestore() {
        property.setStatus("UNDER_REVIEW");
        when(propertyService.resolveReportedListing(100L, true)).thenAnswer(call -> {
            property.setStatus("PUBLISHED");
            property.setReportsReviewedAt(REVIEWED_AT);
            return property;
        });

        service.resolveReportedListing(admin, 100L, true);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_RESTORED), eq(100L), isNull(),
                eq(state("status", "UNDER_REVIEW", "reportsReviewedAt", null)),
                eq(state("status", "PUBLISHED", "reportsReviewedAt", "2026-12-05T10:30")));
    }

    @Test
    @DisplayName("restoring a listing that no longer meets the rules records that it went back to draft")
    void recordsARestoreThatReturnsToDraft() {
        property.setStatus("UNDER_REVIEW");
        when(propertyService.resolveReportedListing(100L, true)).thenAnswer(call -> {
            property.setStatus("DRAFT");
            property.setReportsReviewedAt(REVIEWED_AT);
            return property;
        });

        service.resolveReportedListing(admin, 100L, true);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_RETURNED_TO_DRAFT), eq(100L), isNull(),
                eq(state("status", "UNDER_REVIEW", "reportsReviewedAt", null)),
                eq(state("status", "DRAFT", "reportsReviewedAt", "2026-12-05T10:30")));
    }

    @Test
    @DisplayName("keeping a listing hidden records LISTING_KEPT_HIDDEN")
    void recordsKeepingAListingHidden() {
        property.setStatus("UNDER_REVIEW");
        when(propertyService.resolveReportedListing(100L, false)).thenAnswer(call -> {
            property.setReportsReviewedAt(REVIEWED_AT);
            return property;
        });

        service.resolveReportedListing(admin, 100L, false);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_KEPT_HIDDEN), eq(100L), isNull(),
                eq(state("status", "UNDER_REVIEW", "reportsReviewedAt", null)),
                eq(state("status", "UNDER_REVIEW", "reportsReviewedAt", "2026-12-05T10:30")));
    }

    @Test
    @DisplayName("an unknown listing is a 404 and nothing changes or is recorded")
    void unknownListingIsNotFound() {
        when(propertyService.getPropertyById(7L)).thenThrow(ApiException.notFound("Property not found with id: 7"));

        assertThrows(ApiException.class, () -> service.hideListing(admin, 7L));
        assertThrows(ApiException.class, () -> service.approvePhotos(admin, 7L));

        verify(propertyService, never()).hideListing(any());
        verify(propertyService, never()).approvePhotos(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("if recording fails the failure is not swallowed, so the change rolls back with it")
    void auditFailurePropagates() {
        when(propertyService.hideListing(100L)).thenReturn(property);
        doThrow(new IllegalStateException("audit down"))
                .when(auditService).record(any(), any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.hideListing(admin, 100L));
    }

    // ── deleting a listing ───────────────────────────────────────────────

    private Property aFullListing() {
        User owner = new User();
        owner.setId(5L);
        property.setTitle("Sunny 2BR");
        property.setBuildingName("Acacia Court");
        property.setLocation("Kilimani, Nairobi");
        property.setPrice(85000.0);
        property.setBedrooms(2);
        property.setType("Apartment");
        property.setAvailable(true);
        property.setVerified(true);
        property.setOwner(owner);
        return property;
    }

    @Test
    @DisplayName("deleting records LISTING_DELETED with a full snapshot of the listing and the reason")
    void recordsADeletionWithASnapshot() {
        aFullListing();

        service.deleteListing(admin, 100L, "scam listing");

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_DELETED), eq(100L), eq("scam listing"),
                eq(state("id", 100L, "title", "Sunny 2BR", "buildingName", "Acacia Court",
                        "location", "Kilimani, Nairobi", "status", "PUBLISHED", "ownerId", 5L,
                        "price", 85000.0, "bedrooms", 2, "type", "Apartment",
                        "available", true, "verified", true)),
                isNull());
    }

    @Test
    @DisplayName("the snapshot is taken before the listing is deleted, and the entry is written after")
    void snapshotsFirstThenDeletesThenRecords() {
        aFullListing();
        // Once deleted the listing cannot be looked up any more.
        when(propertyService.getPropertyById(100L))
                .thenReturn(property)
                .thenThrow(ApiException.notFound("Property not found with id: 100"));

        service.deleteListing(admin, 100L, null);

        var order = inOrder(propertyService, auditService);
        order.verify(propertyService).getPropertyById(100L);
        order.verify(propertyService).deleteProperty(100L);
        order.verify(auditService).record(eq(admin), eq(AdminAction.LISTING_DELETED), eq(100L), isNull(),
                any(), isNull());
    }

    @Test
    @DisplayName("a listing with no owner is snapshotted with a null owner")
    void snapshotsAListingWithoutAnOwner() {
        service.deleteListing(admin, 100L, null);

        verify(auditService).record(eq(admin), eq(AdminAction.LISTING_DELETED), eq(100L), isNull(),
                argThat((Map<String, ?> snapshot) ->
                        snapshot != null && snapshot.containsKey("ownerId") && snapshot.get("ownerId") == null),
                isNull());
    }

    @Test
    @DisplayName("deleting an unknown listing is a 404 and nothing is deleted or recorded")
    void deletingAnUnknownListingIsNotFound() {
        when(propertyService.getPropertyById(7L)).thenThrow(ApiException.notFound("Property not found with id: 7"));

        assertThrows(ApiException.class, () -> service.deleteListing(admin, 7L, null));

        verify(propertyService, never()).deleteProperty(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("a deletion reason longer than the log holds is a 400, before anything is deleted")
    void overlongDeletionReasonIsRefusedUpFront() {
        String reason = "x".repeat(AdminAuditLog.REASON_MAX_LENGTH + 1);

        ApiException error = assertThrows(ApiException.class, () -> service.deleteListing(admin, 100L, reason));

        assertEquals(HttpStatus.BAD_REQUEST, error.getStatus());
        verify(propertyService, never()).deleteProperty(any());
        verifyNoInteractions(auditService);
    }

    @Test
    @DisplayName("if recording the deletion fails the failure is not swallowed, so the deletion rolls back")
    void deletionFailsClosedWhenTheEntryFails() {
        doThrow(new IllegalStateException("audit down"))
                .when(auditService).record(any(), any(), any(), any(), any(), any());

        assertThrows(IllegalStateException.class, () -> service.deleteListing(admin, 100L, "scam"));
    }
}
