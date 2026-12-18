package com.roost.service;

import com.roost.dto.ApplicationRequestDto;
import com.roost.exception.ApiException;
import com.roost.model.Application;
import com.roost.model.NotificationType;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.repository.ApplicationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Characterisation tests: who may see and decide a listing's applications,
 * and who is notified, in {@link ApplicationService} today.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * Listing applications and deciding them both require the {@code LANDLORD}
 * role <em>and</em> ownership of the listing; the role check runs first, then
 * the application lookup, then the ownership check, then the status check.
 * Submitting an application, and listing one's own applications, need no
 * particular role. The listing's owner is the only person notified of a new
 * application, and the applicant is the only person notified of a decision.
 *
 * <p>When these checks move to a central authorisation service, every case
 * here must keep passing, or the change in behaviour must be a deliberate,
 * reviewed decision.
 */
@ExtendWith(MockitoExtension.class)
class ApplicationServiceAuthorizationTest {

    private static final long LISTING_ID = 10L;
    private static final long APPLICATION_ID = 50L;

    @Mock private ApplicationRepository applicationRepository;
    @Mock private PropertyService propertyService;
    @Mock private ListingEventService listingEventService;
    @Mock private FirebasePushService firebasePushService;

    @Captor private ArgumentCaptor<Map<String, String>> pushData;

    @InjectMocks
    private ApplicationService applicationService;

    /** A landlord who owns the listing. */
    private User owner;
    /** The same person after switching back to a tenant account: same id, no longer a landlord. */
    private User formerOwner;
    /** A landlord who owns nothing here. */
    private User otherLandlord;
    private User tenant;
    private User admin;
    private Property listing;
    private Application application;

    @BeforeEach
    void setUp() {
        owner = user(1L, Role.LANDLORD);
        formerOwner = user(1L, Role.TENANT);
        otherLandlord = user(2L, Role.LANDLORD);
        tenant = user(3L, Role.TENANT);
        admin = user(4L, Role.ADMIN);

        listing = new Property();
        listing.setId(LISTING_ID);
        listing.setTitle("Sunny Bedsitter");
        listing.setOwner(owner);

        application = new Application();
        application.setId(APPLICATION_ID);
        application.setProperty(listing);
        application.setApplicant(tenant);
        application.setStatus("PENDING");
    }

    // ── Viewing a listing's applications ────────────────────────────────────

    @ParameterizedTest(name = "{0} is refused before the listing is even looked up")
    @ValueSource(strings = {"tenant", "admin", "former-owner"})
    @DisplayName("getPropertyApplications requires the LANDLORD role")
    void getPropertyApplications_callerWithoutLandlordRoleIsRefused(String caller) {
        assertForbidden(() -> applicationService.getPropertyApplications(callerFor(caller), LISTING_ID));

        verifyNoInteractions(propertyService, applicationRepository);
    }

    @Test
    @DisplayName("getPropertyApplications refuses a landlord who does not own the listing")
    void getPropertyApplications_otherLandlordIsRefused() {
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        assertForbidden(() -> applicationService.getPropertyApplications(otherLandlord, LISTING_ID));

        verify(applicationRepository, never()).findByPropertyOrderByCreatedAtDesc(any());
    }

    @Test
    @DisplayName("getPropertyApplications refuses everyone on a listing that has no owner")
    void getPropertyApplications_listingWithoutOwnerIsRefused() {
        listing.setOwner(null);
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        assertForbidden(() -> applicationService.getPropertyApplications(owner, LISTING_ID));

        verify(applicationRepository, never()).findByPropertyOrderByCreatedAtDesc(any());
    }

    @Test
    @DisplayName("getPropertyApplications returns the applications to the owning landlord")
    void getPropertyApplications_owningLandlordSeesThem() {
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);
        when(applicationRepository.findByPropertyOrderByCreatedAtDesc(listing)).thenReturn(List.of(application));

        assertEquals(List.of(application), applicationService.getPropertyApplications(owner, LISTING_ID));
    }

    // ── Deciding an application ─────────────────────────────────────────────

    @ParameterizedTest(name = "{0} is refused before the application is even looked up")
    @ValueSource(strings = {"tenant", "admin", "former-owner"})
    @DisplayName("updateStatus requires the LANDLORD role")
    void updateStatus_callerWithoutLandlordRoleIsRefused(String caller) {
        assertForbidden(() -> applicationService.updateStatus(callerFor(caller), APPLICATION_ID, "APPROVED"));

        verifyNoInteractions(applicationRepository, firebasePushService);
    }

    @Test
    @DisplayName("updateStatus on an unknown application is 404")
    void updateStatus_unknownApplicationIsNotFound() {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.empty());

        ApiException thrown = assertThrows(ApiException.class,
                () -> applicationService.updateStatus(owner, APPLICATION_ID, "APPROVED"));

        assertEquals(HttpStatus.NOT_FOUND, thrown.getStatus());
        verifyNoInteractions(firebasePushService);
    }

    @Test
    @DisplayName("updateStatus refuses a landlord who does not own the application's listing")
    void updateStatus_otherLandlordIsRefused() {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));

        assertForbidden(() -> applicationService.updateStatus(otherLandlord, APPLICATION_ID, "APPROVED"));

        assertEquals("PENDING", application.getStatus());
        verify(applicationRepository, never()).save(any());
        verifyNoInteractions(firebasePushService);
    }

    @Test
    @DisplayName("updateStatus refuses everyone when the application's listing has no owner")
    void updateStatus_listingWithoutOwnerIsRefused() {
        listing.setOwner(null);
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));

        assertForbidden(() -> applicationService.updateStatus(owner, APPLICATION_ID, "APPROVED"));

        verify(applicationRepository, never()).save(any());
    }

    @Test
    @DisplayName("updateStatus checks ownership before the status value, so a non-owner gets 403 not 400")
    void updateStatus_ownershipIsCheckedBeforeTheStatusValue() {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));

        assertForbidden(() -> applicationService.updateStatus(otherLandlord, APPLICATION_ID, "PENDING"));
    }

    @ParameterizedTest(name = "the owner deciding \"{0}\" is a bad request")
    @ValueSource(strings = {"PENDING", "approved", "ACCEPTED", ""})
    @DisplayName("updateStatus accepts only APPROVED or REJECTED, exactly as written")
    void updateStatus_ownerWithAnInvalidStatusIsRejected(String newStatus) {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));

        ApiException thrown = assertThrows(ApiException.class,
                () -> applicationService.updateStatus(owner, APPLICATION_ID, newStatus));

        assertEquals(HttpStatus.BAD_REQUEST, thrown.getStatus());
        assertEquals("PENDING", application.getStatus());
        verify(applicationRepository, never()).save(any());
        verifyNoInteractions(firebasePushService);
    }

    @Test
    @DisplayName("updateStatus with no status at all is a bad request")
    void updateStatus_ownerWithoutAStatusIsRejected() {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));

        ApiException thrown = assertThrows(ApiException.class,
                () -> applicationService.updateStatus(owner, APPLICATION_ID, null));

        assertEquals(HttpStatus.BAD_REQUEST, thrown.getStatus());
        verify(applicationRepository, never()).save(any());
    }

    @ParameterizedTest(name = "the owner deciding {0} saves it and tells the applicant")
    @ValueSource(strings = {"APPROVED", "REJECTED"})
    @DisplayName("updateStatus lets the owning landlord decide and notifies only the applicant")
    void updateStatus_owningLandlordDecidesAndTheApplicantIsNotified(String newStatus) {
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Application result = applicationService.updateStatus(owner, APPLICATION_ID, newStatus);

        assertEquals(newStatus, result.getStatus());
        verify(applicationRepository).save(application);
        verify(firebasePushService).sendToUser(eq(tenant), any(), any(), pushData.capture());
        assertEquals(NotificationType.APPLICATION_STATUS_UPDATE.key(), pushData.getValue().get("type"));
        assertEquals(newStatus, pushData.getValue().get("status"));
        assertEquals(String.valueOf(APPLICATION_ID), pushData.getValue().get("applicationId"));
    }

    @Test
    @DisplayName("updateStatus still saves the decision when the applicant no longer has an account")
    void updateStatus_noNotificationWhenTheApplicantIsGone() {
        application.setApplicant(null);
        when(applicationRepository.findById(APPLICATION_ID)).thenReturn(Optional.of(application));
        when(applicationRepository.save(any(Application.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        Application result = applicationService.updateStatus(owner, APPLICATION_ID, "REJECTED");

        assertEquals("REJECTED", result.getStatus());
        verifyNoInteractions(firebasePushService);
    }

    // ── Submitting and listing one's own applications ───────────────────────

    @Test
    @DisplayName("submitApplication notifies the listing's owner, and only the owner")
    void submitApplication_notifiesTheListingOwner() {
        stubSaveAssigningTheApplicationId();
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        applicationService.submitApplication(tenant, request());

        verify(firebasePushService).sendToUser(eq(owner), any(), any(), pushData.capture());
        assertEquals(NotificationType.APPLICATION_RECEIVED.key(), pushData.getValue().get("type"));
        assertEquals(String.valueOf(LISTING_ID), pushData.getValue().get("propertyId"));
        assertEquals(String.valueOf(APPLICATION_ID), pushData.getValue().get("applicationId"));
    }

    @Test
    @DisplayName("submitApplication saves the application but notifies nobody when the listing has no owner")
    void submitApplication_noNotificationWhenTheListingHasNoOwner() {
        listing.setOwner(null);
        stubSaveAssigningTheApplicationId();
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        applicationService.submitApplication(tenant, request());

        verify(applicationRepository).save(any(Application.class));
        verifyNoInteractions(firebasePushService);
    }

    @ParameterizedTest(name = "{0} can submit an application")
    @ValueSource(strings = {"tenant", "other-landlord", "admin"})
    @DisplayName("submitApplication does not depend on the caller's role")
    void submitApplication_isOpenToEveryRole(String caller) {
        stubSaveAssigningTheApplicationId();
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        applicationService.submitApplication(callerFor(caller), request());

        verify(applicationRepository).save(any(Application.class));
    }

    @Test
    @DisplayName("submitApplication has no guard against the owner applying to their own listing")
    void submitApplication_ownerMayApplyToTheirOwnListing() {
        stubSaveAssigningTheApplicationId();
        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);

        applicationService.submitApplication(owner, request());

        verify(applicationRepository).save(any(Application.class));
        verify(firebasePushService).sendToUser(eq(owner), any(), any(), any());
    }

    @Test
    @DisplayName("getMyApplications returns the caller's own applications whatever their role")
    void getMyApplications_isOpenToEveryRole() {
        when(applicationRepository.findByApplicantOrderByCreatedAtDesc(otherLandlord))
                .thenReturn(List.of(application));

        assertEquals(List.of(application), applicationService.getMyApplications(otherLandlord));
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static User user(long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private User callerFor(String caller) {
        return switch (caller) {
            case "tenant" -> tenant;
            case "admin" -> admin;
            case "former-owner" -> formerOwner;
            case "other-landlord" -> otherLandlord;
            default -> throw new IllegalArgumentException("Unknown caller: " + caller);
        };
    }

    private static ApplicationRequestDto request() {
        ApplicationRequestDto request = new ApplicationRequestDto();
        request.setPropertyId(LISTING_ID);
        request.setFullName("Jane Doe");
        return request;
    }

    private void stubSaveAssigningTheApplicationId() {
        when(applicationRepository.save(any(Application.class))).thenAnswer(invocation -> {
            Application saved = invocation.getArgument(0);
            saved.setId(APPLICATION_ID);
            return saved;
        });
    }

    private static void assertForbidden(Executable action) {
        ApiException thrown = assertThrows(ApiException.class, action);
        assertEquals(HttpStatus.FORBIDDEN, thrown.getStatus());
    }
}
