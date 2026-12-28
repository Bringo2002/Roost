package com.roost.service;

import com.roost.exception.ApiException;
import com.roost.exception.PublicationPolicyException;
import com.roost.exception.PublicationViolation;
import com.roost.model.Property;
import com.roost.model.User;
import com.roost.repository.PropertyRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Security-focused tests for {@link PropertyService}: status override
 * protection, mass-assignment sanitization, and endorsement token generation.
 * Written Red-first — these fail against the pre-fix codebase.
 */
@ExtendWith(MockitoExtension.class)
class PropertyServiceSecurityTest {

    @Mock private PropertyRepository propertyRepository;
    @Mock private com.roost.repository.UserRepository userRepository;
    @Mock private com.roost.repository.ReviewRepository reviewRepository;
    @Mock private com.roost.repository.PropertyReportRepository propertyReportRepository;
    @Mock private com.roost.repository.CommunityCheckRepository communityCheckRepository;
    @Mock private com.roost.repository.ApplicationRepository applicationRepository;
    @Mock private FirebasePushService firebasePushService;
    @Mock private PropertyRiskService propertyRiskService;
    @Mock private org.springframework.context.ApplicationEventPublisher eventPublisher;
    @Mock private GpsReadingPolicy gpsReadingPolicy;
    @Mock private AddressAreaCheck addressAreaCheck;
    @Mock private com.roost.repository.MoveInInspectionRepository moveInInspectionRepository;
    @Mock private com.roost.repository.AuthorityClaimRepository authorityClaimRepository;
    @Mock private FileDeletionQueue fileDeletionQueue;
    @Mock private com.roost.repository.VerificationDocumentRepository verificationDocumentRepository;

    @InjectMocks
    private PropertyService propertyService;

    private User verifiedOwner;
    private Property existingProperty;

    @BeforeEach
    void setUp() {
        verifiedOwner = new User();
        verifiedOwner.setId(1L);
        verifiedOwner.setName("Test Owner");
        verifiedOwner.setPhoneVerified(true);

        existingProperty = new Property();
        existingProperty.setId(10L);
        existingProperty.setTitle("Test Listing");
        existingProperty.setOwner(verifiedOwner);
        existingProperty.setStatus("PUBLISHED");
    }

    /** A listing that satisfies the publication policy, owned by {@link #verifiedOwner}. */
    private Property validListing() {
        Property p = new Property();
        p.setOwner(verifiedOwner);
        p.setTitle("Sunny 1BR in Kilimani");
        p.setPrice(25000);
        p.setLocation("Kilimani");
        p.setLatitude(-1.2921);
        p.setLongitude(36.7872);
        p.setHouseType("1BR");
        p.setImageUrls(List.of("a.jpg", "b.jpg", "c.jpg"));
        p.setLandlordPhone("+254700000000");
        return p;
    }

    private static List<String> codes(PublicationPolicyException ex) {
        return ex.getViolations().stream().map(PublicationViolation::code).toList();
    }

    // ── H1: Status override from UNDER_REVIEW ──────────────────────────────

    @Test
    @DisplayName("updateProperty rejects status change when listing is UNDER_REVIEW")
    void updateProperty_rejectsStatusChangeFromUnderReview() {
        existingProperty.setStatus("UNDER_REVIEW");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = new Property();
        updated.setStatus("PUBLISHED");

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertTrue(ex.getMessage().toLowerCase().contains("review"),
                "Error message should mention review: " + ex.getMessage());
    }

    @Test
    @DisplayName("publishDraft rejects listing that is UNDER_REVIEW")
    void publishDraft_rejectsUnderReviewListing() {
        existingProperty.setStatus("UNDER_REVIEW");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.publishDraft(10L));
        assertTrue(ex.getMessage().toLowerCase().contains("review"),
                "Error message should mention review: " + ex.getMessage());
    }

    @Test
    @DisplayName("updateProperty allows legitimate DRAFT → PUBLISHED transition")
    void updateProperty_allowsDraftToPublished() {
        existingProperty.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setStatus("PUBLISHED");

        Property result = propertyService.updateProperty(10L, updated);
        assertEquals("PUBLISHED", result.getStatus());
    }

    // ── H2: Mass-assignment of trust fields in updateProperty ───────────────

    @Test
    @DisplayName("updateProperty does not copy documentVerified from request body")
    void updateProperty_doesNotCopyDocumentVerified() {
        existingProperty.setDocumentVerified(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setDocumentVerified(true);

        Property result = propertyService.updateProperty(10L, updated);
        assertFalse(result.getDocumentVerified(),
                "documentVerified should not be overwritten by client input");
    }

    @Test
    @DisplayName("updateProperty clears document acceptance when the documents change")
    void updateProperty_changedDocumentsClearAcceptance() {
        existingProperty.setDocumentUrls(new ArrayList<>(List.of("https://docs.example.com/deed.pdf")));
        existingProperty.setDocumentVerified(true);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setDocumentUrls(new ArrayList<>(List.of("https://docs.example.com/other.pdf")));

        Property result = propertyService.updateProperty(10L, updated);
        assertFalse(result.getDocumentVerified(),
                "replacing the documents must not keep the old acceptance");
    }

    @Test
    @DisplayName("updateProperty clears document acceptance when the documents are removed")
    void updateProperty_removedDocumentsClearAcceptance() {
        existingProperty.setDocumentUrls(new ArrayList<>(List.of("https://docs.example.com/deed.pdf")));
        existingProperty.setDocumentVerified(true);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setDocumentUrls(new ArrayList<>());

        Property result = propertyService.updateProperty(10L, updated);
        assertFalse(result.getDocumentVerified());
    }

    @Test
    @DisplayName("updateProperty keeps document acceptance when the same documents are sent again")
    void updateProperty_sameDocumentsKeepAcceptance() {
        existingProperty.setDocumentUrls(new ArrayList<>(List.of(
                "https://docs.example.com/deed.pdf", "https://docs.example.com/id.jpg")));
        existingProperty.setDocumentVerified(true);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        // Same files, different order: an ordinary edit of other fields.
        Property updated = validListing();
        updated.setDocumentUrls(new ArrayList<>(List.of(
                "https://docs.example.com/id.jpg", "https://docs.example.com/deed.pdf")));

        Property result = propertyService.updateProperty(10L, updated);
        assertTrue(result.getDocumentVerified(),
                "an edit that doesn't touch the documents must not lose the acceptance");
    }

    @Test
    @DisplayName("updateProperty does not copy landlordEndorsed from request body")
    void updateProperty_doesNotCopyLandlordEndorsed() {
        existingProperty.setLandlordEndorsed(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setLandlordEndorsed(true);

        Property result = propertyService.updateProperty(10L, updated);
        assertFalse(result.isLandlordEndorsed(),
                "landlordEndorsed should not be overwritten by client input");
    }

    @Test
    @DisplayName("updateProperty does not copy endorsementToken from request body")
    void updateProperty_doesNotCopyEndorsementToken() {
        existingProperty.setEndorsementToken("server-generated-token");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setEndorsementToken("attacker-chosen-token");

        Property result = propertyService.updateProperty(10L, updated);
        assertEquals("server-generated-token", result.getEndorsementToken(),
                "endorsementToken should not be overwritten by client input");
    }

    // ── M5: Endorsement token must be server-generated ──────────────────────

    @Test
    @DisplayName("addProperty generates a server-side endorsement token")
    void addProperty_serverGeneratesEndorsementToken() {
        Property input = new Property();
        input.setTitle("New Listing");
        input.setOwner(verifiedOwner);
        input.setStatus("DRAFT");
        input.setEndorsementToken("client-chosen"); // client tries to set it

        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> {
                    Property saved = inv.getArgument(0);
                    saved.setId(99L);
                    return saved;
                });

        Property result = propertyService.addProperty(input);
        assertNotNull(result.getEndorsementToken(),
                "endorsementToken should be generated server-side");
        assertNotEquals("client-chosen", result.getEndorsementToken(),
                "endorsementToken must not be the client-supplied value");
        // Should be a valid UUID format
        assertDoesNotThrow(() -> java.util.UUID.fromString(result.getEndorsementToken()),
                "endorsementToken should be a valid UUID");
    }

    // ── H1 supplement: Status whitelist ───────────────────────────────────

    @Test
    @DisplayName("updateProperty rejects an arbitrary/invalid status value")
    void updateProperty_rejectsArbitraryStatus() {
        existingProperty.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = new Property();
        updated.setStatus("HACKED");

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertTrue(ex.getMessage().toLowerCase().contains("status"),
                "Error message should mention status: " + ex.getMessage());
    }

    @Test
    @DisplayName("updateProperty rejects landlord setting status to UNDER_REVIEW")
    void updateProperty_rejectsTransitionToUnderReview() {
        existingProperty.setStatus("PUBLISHED");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = new Property();
        updated.setStatus("UNDER_REVIEW");

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertTrue(ex.getMessage().toLowerCase().contains("status"),
                "Error message should mention status: " + ex.getMessage());
    }

    // ── Published listings are never silently unpublished by an edit ──────

    @Test
    @DisplayName("updateProperty rejects PUBLISHED → DRAFT and leaves the listing live")
    void updateProperty_rejectsPublishedToDraft() {
        existingProperty.setStatus("PUBLISHED");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = new Property();
        updated.setStatus("DRAFT");

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT, ex.getStatus());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("updateProperty keeps a published listing PUBLISHED when status is unchanged")
    void updateProperty_keepsPublishedWhenStatusUnchanged() {
        existingProperty.setStatus("PUBLISHED");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setStatus("PUBLISHED");

        Property result = propertyService.updateProperty(10L, updated);
        assertEquals("PUBLISHED", result.getStatus());
    }

    @Test
    @DisplayName("updateProperty keeps a draft a DRAFT when saved as DRAFT")
    void updateProperty_keepsDraftWhenSavedAsDraft() {
        existingProperty.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property updated = new Property();
        updated.setStatus("DRAFT");

        Property result = propertyService.updateProperty(10L, updated);
        assertEquals("DRAFT", result.getStatus());
    }

    // ── Publication policy is enforced on every publish route ──────────────

    @Test
    @DisplayName("addProperty rejects an incomplete listing created as PUBLISHED")
    void addProperty_rejectsIncompletePublishedListing() {
        Property input = new Property();
        input.setOwner(verifiedOwner);
        input.setStatus("PUBLISHED");

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.addProperty(input));
        assertTrue(codes(ex).contains("TITLE_REQUIRED"), "violations: " + codes(ex));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("addProperty accepts a complete listing created as PUBLISHED")
    void addProperty_acceptsCompletePublishedListing() {
        Property input = validListing();
        input.setStatus("PUBLISHED");
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.addProperty(input);
        assertEquals("PUBLISHED", result.getStatus());
    }

    @Test
    @DisplayName("publishDraft rejects an incomplete draft")
    void publishDraft_rejectsIncompleteDraft() {
        existingProperty.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.publishDraft(10L));
        assertTrue(codes(ex).contains("PRICE_INVALID"), "violations: " + codes(ex));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("publishDraft still requires the owner's phone to be verified")
    void publishDraft_rejectsUnverifiedOwnerPhone() {
        Property draft = validListing();
        draft.setStatus("DRAFT");
        verifiedOwner.setPhoneVerified(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(draft));

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.publishDraft(10L));
        assertEquals(List.of("OWNER_PHONE_UNVERIFIED"), codes(ex));
    }

    @Test
    @DisplayName("publishDraft publishes a complete draft")
    void publishDraft_publishesCompleteDraft() {
        Property draft = validListing();
        draft.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(draft));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.publishDraft(10L);
        assertEquals("PUBLISHED", result.getStatus());
    }

    @Test
    @DisplayName("updateProperty rejects publishing an incomplete draft")
    void updateProperty_rejectsPublishingIncompleteDraft() {
        existingProperty.setStatus("DRAFT");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = validListing();
        updated.setTitle(" ");
        updated.setStatus("PUBLISHED");

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertEquals(List.of("TITLE_REQUIRED"), codes(ex));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("updateProperty rejects an edit that leaves a live listing incomplete")
    void updateProperty_rejectsEditThatBlanksLiveListing() {
        existingProperty.setStatus("PUBLISHED");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = validListing();
        updated.setPrice(0);
        updated.setStatus("PUBLISHED");

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.updateProperty(10L, updated));
        assertEquals(List.of("PRICE_INVALID"), codes(ex));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    // ── GPS verification is decided by the server-side policy ──────────────

    private static GpsReading someReading() {
        return new GpsReading(-1.2921, 36.7872, 12.0, 1_800_000_000_000L);
    }

    @Test
    @DisplayName("verifyGpsLocation rejects every outcome except PASS and verifies nothing")
    void verifyGpsLocation_rejectsWhenPolicyRejects() {
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        existingProperty.setGpsVerified(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        for (GpsReadingPolicy.Outcome outcome : List.of(
                GpsReadingPolicy.Outcome.INVALID,
                GpsReadingPolicy.Outcome.STALE,
                GpsReadingPolicy.Outcome.TOO_INACCURATE,
                GpsReadingPolicy.Outcome.TOO_FAR)) {
            when(gpsReadingPolicy.evaluate(anyDouble(), anyDouble(), any(GpsReading.class), anyLong()))
                    .thenReturn(new GpsReadingPolicy.Verdict(outcome, 350.0));

            ApiException ex = assertThrows(ApiException.class,
                    () -> propertyService.verifyGpsLocation(10L, someReading()), outcome.name());
            assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatus(), outcome.name());
        }
        assertFalse(existingProperty.isGpsVerified());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("verifyGpsLocation tells the lister how far away they are when too far")
    void verifyGpsLocation_tooFarReportsDistance() {
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(gpsReadingPolicy.evaluate(anyDouble(), anyDouble(), any(GpsReading.class), anyLong()))
                .thenReturn(new GpsReadingPolicy.Verdict(GpsReadingPolicy.Outcome.TOO_FAR, 350.0));

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.verifyGpsLocation(10L, someReading()));
        assertTrue(ex.getMessage().contains("350m"), ex.getMessage());
    }

    @Test
    @DisplayName("verifyGpsLocation marks the listing verified when the policy passes")
    void verifyGpsLocation_verifiesOnPass() {
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        existingProperty.setGpsVerified(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));
        GpsReading reading = someReading();
        when(gpsReadingPolicy.evaluate(eq(-1.2921), eq(36.7872), eq(reading), anyLong()))
                .thenReturn(new GpsReadingPolicy.Verdict(GpsReadingPolicy.Outcome.PASS, 4.0));
        existingProperty.setLocation("Kilimani, Nairobi");
        when(addressAreaCheck.check("Kilimani, Nairobi", "KE", -1.2921, 36.7872))
                .thenReturn(AddressAreaCheck.Outcome.MATCHES);

        Property result = propertyService.verifyGpsLocation(10L, reading);

        assertTrue(result.isGpsVerified());
        assertNotNull(result.getGpsVerifiedAt());
    }

    @Test
    @DisplayName("verifyGpsLocation needs a pinned location and doesn't consult the policy without one")
    void verifyGpsLocation_requiresPinnedLocation() {
        existingProperty.setLatitude(null);
        existingProperty.setLongitude(null);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        assertThrows(ApiException.class, () -> propertyService.verifyGpsLocation(10L, someReading()));
        verifyNoInteractions(gpsReadingPolicy);
    }

    // ── The pin must be in the area the address names ───────────────────────

    /** A listing at a pinned location whose fresh reading passes the GPS policy. */
    private void givenPassingReadingAt(String address) {
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        existingProperty.setLocation(address);
        existingProperty.setGpsVerified(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(gpsReadingPolicy.evaluate(anyDouble(), anyDouble(), any(GpsReading.class), anyLong()))
                .thenReturn(new GpsReadingPolicy.Verdict(GpsReadingPolicy.Outcome.PASS, 4.0));
    }

    @Test
    @DisplayName("verifyGpsLocation refuses when the pin is outside the area the address names")
    void verifyGpsLocation_rejectsPinOutsideTheAddressArea() {
        givenPassingReadingAt("Westlands, Nairobi");
        when(addressAreaCheck.check(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenReturn(AddressAreaCheck.Outcome.OUTSIDE_AREA);

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.verifyGpsLocation(10L, someReading()));

        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("Westlands, Nairobi"), ex.getMessage());
        assertFalse(existingProperty.isGpsVerified());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("verifyGpsLocation asks for a better address when it matches nothing on the map")
    void verifyGpsLocation_rejectsAnUnrecognisedAddress() {
        givenPassingReadingAt("asdf qwerty");
        when(addressAreaCheck.check(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenReturn(AddressAreaCheck.Outcome.NOT_FOUND);

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.verifyGpsLocation(10L, someReading()));

        assertEquals(org.springframework.http.HttpStatus.BAD_REQUEST, ex.getStatus());
        assertTrue(ex.getMessage().contains("Kilimani, Nairobi"), "should show an example: " + ex.getMessage());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("verifyGpsLocation answers 503 and verifies nothing when the address can't be checked")
    void verifyGpsLocation_unavailableAddressCheckIsNotWavedThrough() {
        givenPassingReadingAt("Kilimani, Nairobi");
        when(addressAreaCheck.check(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenReturn(AddressAreaCheck.Outcome.UNAVAILABLE);

        ApiException ex = assertThrows(ApiException.class,
                () -> propertyService.verifyGpsLocation(10L, someReading()));

        assertEquals(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertFalse(existingProperty.isGpsVerified());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("verifyGpsLocation still verifies when the address check is switched off")
    void verifyGpsLocation_verifiesWhenAddressCheckIsSkipped() {
        givenPassingReadingAt("Kilimani, Nairobi");
        when(addressAreaCheck.check(anyString(), anyString(), anyDouble(), anyDouble()))
                .thenReturn(AddressAreaCheck.Outcome.SKIPPED);
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        assertTrue(propertyService.verifyGpsLocation(10L, someReading()).isGpsVerified());
    }

    @Test
    @DisplayName("verifyGpsLocation needs an address, and doesn't geocode a blank one")
    void verifyGpsLocation_requiresAnAddress() {
        givenPassingReadingAt("   ");

        assertThrows(ApiException.class, () -> propertyService.verifyGpsLocation(10L, someReading()));
        verifyNoInteractions(addressAreaCheck);
    }

    @Test
    @DisplayName("verifyGpsLocation only checks the address once the reading itself has passed")
    void verifyGpsLocation_addressCheckComesAfterTheReadingCheck() {
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        existingProperty.setLocation("Kilimani, Nairobi");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(gpsReadingPolicy.evaluate(anyDouble(), anyDouble(), any(GpsReading.class), anyLong()))
                .thenReturn(new GpsReadingPolicy.Verdict(GpsReadingPolicy.Outcome.TOO_FAR, 900.0));

        assertThrows(ApiException.class, () -> propertyService.verifyGpsLocation(10L, someReading()));
        verifyNoInteractions(addressAreaCheck);
    }

    // ── Verification only vouches for the pin and address it was earned at ──

    /** A verified draft pinned in Kilimani, ready to be edited. */
    private void givenVerifiedDraftInKilimani() {
        existingProperty.setStatus("DRAFT");
        existingProperty.setLatitude(-1.2921);
        existingProperty.setLongitude(36.7872);
        existingProperty.setLocation("Kilimani, Nairobi");
        existingProperty.setGpsVerified(true);
        existingProperty.setGpsVerifiedAt(java.time.LocalDateTime.now());
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private Property draftEditAt(double lat, double lng, String location) {
        Property updated = new Property();
        updated.setStatus("DRAFT");
        updated.setLatitude(lat);
        updated.setLongitude(lng);
        updated.setLocation(location);
        return updated;
    }

    @Test
    @DisplayName("updateProperty clears GPS verification when the address text changes")
    void updateProperty_clearsGpsVerificationWhenTheAddressChanges() {
        givenVerifiedDraftInKilimani();

        Property result = propertyService.updateProperty(10L, draftEditAt(-1.2921, 36.7872, "Westlands, Nairobi"));

        assertFalse(result.isGpsVerified());
        assertNull(result.getGpsVerifiedAt());
    }

    @Test
    @DisplayName("updateProperty keeps GPS verification when only the address's case or spacing changes")
    void updateProperty_keepsGpsVerificationForFormattingOnlyAddressChanges() {
        givenVerifiedDraftInKilimani();

        Property result = propertyService.updateProperty(10L, draftEditAt(-1.2921, 36.7872, "  kilimani,   NAIROBI "));

        assertTrue(result.isGpsVerified());
    }

    @Test
    @DisplayName("updateProperty clears GPS verification when the pin moves")
    void updateProperty_clearsGpsVerificationWhenThePinMoves() {
        givenVerifiedDraftInKilimani();

        // about 110 m north: previously tolerated, now a different location
        Property result = propertyService.updateProperty(10L, draftEditAt(-1.2911, 36.7872, "Kilimani, Nairobi"));

        assertFalse(result.isGpsVerified());
        assertNull(result.getGpsVerifiedAt());
    }

    @Test
    @DisplayName("updateProperty keeps GPS verification when the same pin is saved again")
    void updateProperty_keepsGpsVerificationWhenNothingMoved() {
        givenVerifiedDraftInKilimani();

        Property result = propertyService.updateProperty(10L, draftEditAt(-1.2921, 36.7872, "Kilimani, Nairobi"));

        assertTrue(result.isGpsVerified());
        assertNotNull(result.getGpsVerifiedAt());
    }

    @Test
    @DisplayName("updateProperty tolerates a few metres of rounding in the pin")
    void updateProperty_toleratesRoundingInThePin() {
        givenVerifiedDraftInKilimani();

        // about 3 m north
        Property result = propertyService.updateProperty(10L, draftEditAt(-1.29207, 36.7872, "Kilimani, Nairobi"));

        assertTrue(result.isGpsVerified());
    }

    // ── Restoring a reviewed listing meets the publication rules too ────────

    private Property reportedListing() {
        Property p = validListing();
        p.setStatus("UNDER_REVIEW");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(p));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));
        return p;
    }

    @Test
    @DisplayName("resolveReportedListing puts a complete listing back live and tells the owner")
    void resolveReportedListing_restoresACompleteListing() {
        reportedListing();

        Property result = propertyService.resolveReportedListing(10L, true);

        assertEquals("PUBLISHED", result.getStatus());
        assertNotNull(result.getReportsReviewedAt());
        verify(firebasePushService).sendToUser(
                eq(verifiedOwner), eq("Your listing is back up"), anyString(), anyMap());
    }

    @Test
    @DisplayName("resolveReportedListing returns an incomplete listing to draft and says what to fix")
    void resolveReportedListing_returnsAnIncompleteListingToDraft() {
        Property listing = reportedListing();
        listing.setTitle(" ");

        Property result = propertyService.resolveReportedListing(10L, true);

        assertEquals("DRAFT", result.getStatus());
        assertNotNull(result.getReportsReviewedAt());
        verify(firebasePushService).sendToUser(
                eq(verifiedOwner), eq("Almost there"),
                contains("Give your listing a title."), anyMap());
        verify(firebasePushService, never()).sendToUser(
                any(User.class), eq("Your listing is back up"), anyString(), anyMap());
    }

    @Test
    @DisplayName("resolveReportedListing won't restore a listing whose owner's phone isn't verified")
    void resolveReportedListing_requiresAVerifiedOwnerPhone() {
        reportedListing();
        verifiedOwner.setPhoneVerified(false);

        Property result = propertyService.resolveReportedListing(10L, true);

        assertEquals("DRAFT", result.getStatus());
        verify(firebasePushService).sendToUser(
                eq(verifiedOwner), eq("Almost there"),
                contains("Verify your phone number"), anyMap());
    }

    @Test
    @DisplayName("resolveReportedListing leaves a listing hidden and tells the owner it stays paused when not restoring")
    void resolveReportedListing_leavesItHiddenWhenNotRestoring() {
        reportedListing();

        Property result = propertyService.resolveReportedListing(10L, false);

        assertEquals("UNDER_REVIEW", result.getStatus());
        assertNotNull(result.getReportsReviewedAt());
        verify(firebasePushService).sendToUser(
                eq(verifiedOwner), eq("Update on your listing"), anyString(), anyMap());
    }

    // ── Listing lifecycle integrity ────────────────────────────────────────

    @Test
    @DisplayName("addProperty rejects a status a new listing can't be created in")
    void addProperty_rejectsStatusOtherThanDraftOrPublished() {
        for (String status : List.of("UNDER_REVIEW", "RENTED", "ARCHIVED", "whatever")) {
            Property input = validListing();
            input.setStatus(status);

            ApiException ex = assertThrows(ApiException.class,
                    () -> propertyService.addProperty(input), status);
            assertTrue(ex.getMessage().contains("Invalid status"), ex.getMessage());
        }
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("addProperty stamps the listing's dates itself")
    void addProperty_stampsListedAndConfirmedDates() {
        Property input = validListing();
        input.setStatus("DRAFT");
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.addProperty(input);

        assertNotNull(result.getListedAt());
        assertNotNull(result.getLastConfirmedAt());
    }

    @Test
    @DisplayName("publishing a draft puts it on the market, even if the reminder job had paused it")
    void publishDraft_opensTheListingToTenants() {
        Property draft = validListing();
        draft.setStatus("DRAFT");
        draft.setAvailable(false);
        draft.setRemindedAt(java.time.LocalDateTime.now().minusDays(3));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(draft));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.publishDraft(10L);

        assertTrue(result.isAvailable());
        assertNull(result.getRemindedAt());
    }

    @Test
    @DisplayName("updateProperty puts a draft on the market when it is published")
    void updateProperty_draftToPublishedOpensTheListing() {
        existingProperty.setStatus("DRAFT");
        existingProperty.setAvailable(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setStatus("PUBLISHED");

        assertTrue(propertyService.updateProperty(10L, updated).isAvailable());
    }

    @Test
    @DisplayName("editing a live listing keeps the availability the edit sends, so a rented listing stays hidden")
    void updateProperty_editOfLiveListingKeepsAvailability() {
        existingProperty.setStatus("PUBLISHED");
        existingProperty.setAvailable(false);
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        // updateProperty is a full overwrite, so the edit form's own value wins;
        // publishing must only force availability on a not-live -> live change.
        Property updated = validListing();
        updated.setStatus("PUBLISHED");
        updated.setAvailable(false);

        assertFalse(propertyService.updateProperty(10L, updated).isAvailable());
    }

    @Test
    @DisplayName("deleteProperty queues the listing's files and removes the listing")
    void deleteProperty_queuesFilesThenDeletes() {
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        propertyService.deleteProperty(10L);

        var order = inOrder(fileDeletionQueue, propertyRepository);
        order.verify(fileDeletionQueue).queueListingFiles(existingProperty);
        order.verify(propertyRepository).delete(existingProperty);
    }

    private static com.roost.model.VerificationDocument storedDocument(
            com.roost.model.VerificationDocument.DocType type, String key) {
        com.roost.model.VerificationDocument document = new com.roost.model.VerificationDocument();
        document.setDocType(type);
        document.setStorageKey(key);
        document.setAiOpinion("read from the document");
        return document;
    }

    @Test
    @DisplayName("deleteProperty removes a private document no other listing refers to")
    void deleteProperty_retiresUnreferencedPrivateDocument() {
        var document = storedDocument(com.roost.model.VerificationDocument.DocType.TITLE_DEED, "docs/deed");
        existingProperty.setDocumentUrls(new ArrayList<>(java.util.List.of("private-doc:41")));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(verificationDocumentRepository.findById(41L)).thenReturn(Optional.of(document));

        propertyService.deleteProperty(10L);

        verify(fileDeletionQueue).queuePrivateKey("docs/deed");
        verify(verificationDocumentRepository).save(document);
        org.junit.jupiter.api.Assertions.assertNotNull(document.getDeletedAt());
        org.junit.jupiter.api.Assertions.assertNull(document.getAiOpinion());
    }

    @Test
    @DisplayName("deleteProperty keeps a private document another listing still refers to")
    void deleteProperty_keepsSharedPrivateDocument() {
        existingProperty.setDocumentUrls(new ArrayList<>(java.util.List.of("private-doc:41")));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.isMediaUrlInUse("private-doc:41")).thenReturn(true);

        propertyService.deleteProperty(10L);

        verify(fileDeletionQueue, never()).queuePrivateKey(org.mockito.ArgumentMatchers.anyString());
        verifyNoInteractions(verificationDocumentRepository);
    }

    @Test
    @DisplayName("deleteProperty never removes an identity document")
    void deleteProperty_keepsIdentityDocument() {
        var passport = storedDocument(com.roost.model.VerificationDocument.DocType.PASSPORT, "docs/passport");
        existingProperty.setDocumentUrls(new ArrayList<>(java.util.List.of("private-doc:42")));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(verificationDocumentRepository.findById(42L)).thenReturn(Optional.of(passport));

        propertyService.deleteProperty(10L);

        verify(fileDeletionQueue, never()).queuePrivateKey(org.mockito.ArgumentMatchers.anyString());
        org.junit.jupiter.api.Assertions.assertNull(passport.getDeletedAt());
    }

    @Test
    @DisplayName("deleteProperty refuses, and queues nothing, when move-in inspections exist")
    void deleteProperty_refusesWhenInspectionsExist() {
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(moveInInspectionRepository.existsByProperty(existingProperty)).thenReturn(true);

        assertThrows(ApiException.class, () -> propertyService.deleteProperty(10L));

        verify(propertyRepository, never()).delete(any(Property.class));
        verifyNoInteractions(fileDeletionQueue);
    }

    @Test
    @DisplayName("deleteProperty refuses, and queues nothing, when an authority claim exists")
    void deleteProperty_refusesWhenAuthorityClaimsExist() {
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(authorityClaimRepository.existsByPropertyId(10L)).thenReturn(true);

        assertThrows(ApiException.class, () -> propertyService.deleteProperty(10L));

        verify(propertyRepository, never()).delete(any(Property.class));
        verifyNoInteractions(fileDeletionQueue);
    }

    // ── Input limits ───────────────────────────────────────────────────────

    @Test
    @DisplayName("addProperty rejects a listing over the limits, even as a draft, and saves nothing")
    void addProperty_rejectsOverLimitDraft() {
        Property input = validListing();
        input.setStatus("DRAFT");
        input.setTitle("x".repeat(300));
        input.setImageUrls(new ArrayList<>(java.util.Collections.nCopies(ListingLimits.MAX_PHOTOS + 1, "a.jpg")));

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.addProperty(input));

        assertTrue(codes(ex).containsAll(List.of("TEXT_TOO_LONG", "TOO_MANY")), "violations: " + codes(ex));
        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("updateProperty rejects an over-limit edit before changing the listing")
    void updateProperty_rejectsOverLimitEditWithoutChangingAnything() {
        existingProperty.setStatus("DRAFT");
        existingProperty.setTitle("Original");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));

        Property updated = validListing();
        updated.setStatus("DRAFT");
        updated.setPrice(ListingLimits.MAX_AMOUNT + 1);

        PublicationPolicyException ex = assertThrows(PublicationPolicyException.class,
                () -> propertyService.updateProperty(10L, updated));

        assertEquals(List.of("AMOUNT_OUT_OF_RANGE"), codes(ex));
        assertEquals("Original", existingProperty.getTitle());
        verify(propertyRepository, never()).save(any(Property.class));
    }

    // ── Retrying a create ──────────────────────────────────────────────────

    @Test
    @DisplayName("addProperty stores the request key, trimmed, on a first create")
    void addProperty_storesTheRequestKey() {
        Property input = validListing();
        input.setStatus("DRAFT");
        input.setClientRequestId("  key-1  ");
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.addProperty(input);

        assertEquals("key-1", result.getClientRequestId());
        verify(propertyRepository).findByOwnerIdAndClientRequestId(1L, "key-1");
    }

    @Test
    @DisplayName("a retry with the same key updates the listing it already made instead of creating another")
    void addProperty_retryWithTheSameKeyReusesTheListing() {
        existingProperty.setStatus("DRAFT");
        existingProperty.setClientRequestId("key-1");
        when(propertyRepository.findByOwnerIdAndClientRequestId(1L, "key-1"))
                .thenReturn(Optional.of(existingProperty));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property retry = validListing();
        retry.setStatus("DRAFT");
        retry.setTitle("Newer title");
        retry.setClientRequestId("key-1");

        Property result = propertyService.addProperty(retry);

        // The row made by the first attempt carries the latest state, and no
        // second row was inserted.
        assertSame(existingProperty, result);
        assertEquals(10L, result.getId());
        assertEquals("Newer title", result.getTitle());
        ArgumentCaptor<Property> saved = ArgumentCaptor.forClass(Property.class);
        verify(propertyRepository, atLeastOnce()).save(saved.capture());
        assertTrue(saved.getAllValues().stream().allMatch(p -> p == existingProperty),
                "only the existing row may be saved");
    }

    @Test
    @DisplayName("a blank request key is ignored and nothing is looked up")
    void addProperty_blankRequestKeyIsIgnored() {
        Property input = validListing();
        input.setStatus("DRAFT");
        input.setClientRequestId("   ");
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property result = propertyService.addProperty(input);

        assertNull(result.getClientRequestId());
        verify(propertyRepository, never()).findByOwnerIdAndClientRequestId(any(), any());
    }

    @Test
    @DisplayName("updateProperty never changes the request key")
    void updateProperty_leavesTheRequestKeyAlone() {
        existingProperty.setStatus("DRAFT");
        existingProperty.setClientRequestId("key-1");
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class))).thenAnswer(inv -> inv.getArgument(0));

        Property updated = validListing();
        updated.setStatus("DRAFT");
        updated.setClientRequestId("other");

        assertEquals("key-1", propertyService.updateProperty(10L, updated).getClientRequestId());
    }

    @Test
    @DisplayName("an old reminder cannot relist a property taken down since")
    void confirmRefusesAListingTakenDown() {
        Property rented = new Property();
        rented.setId(70L);
        rented.setAvailable(false);
        when(propertyRepository.findById(70L)).thenReturn(Optional.of(rented));

        assertThrows(ApiException.class, () -> propertyService.confirmAvailability(70L));

        verify(propertyRepository, never()).save(any(Property.class));
    }

    @Test
    @DisplayName("a listing paused for no answer can still be confirmed")
    void confirmRevivesAPausedListing() {
        Property paused = new Property();
        paused.setId(71L);
        paused.setAvailable(false);
        paused.setRemindedAt(java.time.LocalDateTime.now().minusDays(2));
        when(propertyRepository.findById(71L)).thenReturn(Optional.of(paused));
        when(propertyRepository.save(paused)).thenReturn(paused);

        propertyService.confirmAvailability(71L);

        assertTrue(paused.isAvailable());
        assertNull(paused.getRemindedAt());
    }

    private Property editPausedListing(boolean available) {
        existingProperty.setAvailable(false);
        existingProperty.setRemindedAt(java.time.LocalDateTime.now().minusDays(2));
        when(propertyRepository.findById(10L)).thenReturn(Optional.of(existingProperty));
        when(propertyRepository.save(any(Property.class)))
                .thenAnswer(inv -> inv.getArgument(0));
        Property updated = validListing();
        updated.setAvailable(available);
        return propertyService.updateProperty(10L, updated);
    }

    @Test
    @DisplayName("an edit that relists a paused listing clears its old reminder")
    void updateProperty_relistingClearsReminder() {
        assertNull(editPausedListing(true).getRemindedAt());
    }

    @Test
    @DisplayName("an edit that leaves a paused listing off keeps it confirmable")
    void updateProperty_stillPausedKeepsReminder() {
        assertTrue(editPausedListing(false).getRemindedAt() != null);
    }
}
