package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminListingService;
import com.roost.service.PropertyRiskService;
import com.roost.service.PropertyService;
import com.roost.service.RateLimiterService;
import com.roost.service.RentEstimateService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Characterisation tests: who may act on a listing through
 * {@link PropertyController} today.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * The listing write endpoints (confirm, verify-gps, update, availability,
 * publish) require the caller to hold the {@code LANDLORD} role <em>and</em>
 * to be the listing's owner. Delete additionally lets a platform admin act, through
 * the audited admin path rather than the owner's direct delete.
 * Reading a non-published listing through the detail endpoint is limited to
 * its owner, with no role requirement. A listing with no owner can be
 * acted on by nobody except an admin deleting it.
 *
 * <p>When these checks move to a central authorisation service, every case
 * here must keep passing, or the change in behaviour must be a deliberate,
 * reviewed decision.
 */
class PropertyControllerAuthorizationTest {

    private static final long LISTING_ID = 100L;
    private static final String LISTING_URL = "/api/properties/" + LISTING_ID;
    private static final String JSON = "application/json";

    private PropertyService propertyService;
    private AdminListingService adminListingService;
    private MockMvc mockMvc;

    /** A landlord who owns the listing. */
    private User owner;
    /** The same person after switching back to a tenant account: same id, no longer a landlord. */
    private User formerOwner;
    /** A landlord who owns nothing here. */
    private User otherLandlord;
    private User admin;
    private Property listing;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        adminListingService = mock(AdminListingService.class);

        PropertyController controller = new PropertyController(
                propertyService, mock(PropertyRiskService.class),
                mock(RentEstimateService.class), mock(RateLimiterService.class), adminListingService, PropertyControllerTestSupport.authorization());

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                // Pin JSON explicitly: standaloneSetup() otherwise picks up an XML
                // converter from the classpath ahead of Jackson (see the note in
                // PropertyControllerPrivacyTest).
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        owner = user(1L, Role.LANDLORD);
        formerOwner = user(1L, Role.TENANT);
        otherLandlord = user(2L, Role.LANDLORD);
        admin = user(3L, Role.ADMIN);

        listing = new Property();
        listing.setId(LISTING_ID);
        listing.setTitle("Sunny Bedsitter");
        listing.setStatus("PUBLISHED");
        listing.setOwner(owner);

        when(propertyService.getPropertyById(LISTING_ID)).thenReturn(listing);
        when(propertyService.getPropertyDetail(LISTING_ID)).thenReturn(listing);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    // ── Write endpoints: confirm, verify-gps, update, availability, publish ──

    @ParameterizedTest(name = "{0}: an anonymous caller gets 401 and nothing changes")
    @ValueSource(strings = {"confirm", "verify-gps", "update", "availability", "publish"})
    @DisplayName("listing write endpoints refuse an anonymous caller")
    void writeEndpoints_anonymousCallerGets401(String action) throws Exception {
        perform(action).andExpect(status().isUnauthorized());

        verifyNothingChanged(action);
    }

    @ParameterizedTest(name = "{0}: a landlord who is not the owner gets 403")
    @ValueSource(strings = {"confirm", "verify-gps", "update", "availability", "publish"})
    @DisplayName("listing write endpoints refuse a landlord who does not own the listing")
    void writeEndpoints_otherLandlordGets403(String action) throws Exception {
        authenticateAs(otherLandlord);

        perform(action).andExpect(status().isForbidden());

        verifyNothingChanged(action);
    }

    @ParameterizedTest(name = "{0}: the owner, no longer a landlord, gets 403")
    @ValueSource(strings = {"confirm", "verify-gps", "update", "availability", "publish"})
    @DisplayName("listing write endpoints require the LANDLORD role as well as ownership")
    void writeEndpoints_ownerWithoutLandlordRoleGets403(String action) throws Exception {
        authenticateAs(formerOwner);

        perform(action).andExpect(status().isForbidden());

        verifyNothingChanged(action);
    }

    @ParameterizedTest(name = "{0}: a platform admin gets 403")
    @ValueSource(strings = {"confirm", "verify-gps", "update", "availability", "publish"})
    @DisplayName("listing write endpoints do not let a platform admin act as the owner")
    void writeEndpoints_adminGets403(String action) throws Exception {
        authenticateAs(admin);

        perform(action).andExpect(status().isForbidden());

        verifyNothingChanged(action);
    }

    @ParameterizedTest(name = "{0}: a listing with no owner is refused even to a landlord")
    @ValueSource(strings = {"confirm", "verify-gps", "update", "availability", "publish"})
    @DisplayName("listing write endpoints refuse everyone on a listing that has no owner")
    void writeEndpoints_listingWithoutOwnerGets403(String action) throws Exception {
        listing.setOwner(null);
        authenticateAs(owner);

        perform(action).andExpect(status().isForbidden());

        verifyNothingChanged(action);
    }

    @ParameterizedTest(name = "{0}: the owning landlord succeeds")
    @ValueSource(strings = {"confirm", "update", "availability", "publish"})
    @DisplayName("listing write endpoints accept the owning landlord")
    void writeEndpoints_owningLandlordSucceeds(String action) throws Exception {
        stubSuccess(action);
        authenticateAs(owner);

        perform(action)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(100));

        verifyChanged(action);
    }

    // ── Delete: the owner directly, or a platform admin through the audited path ──

    @Test
    @DisplayName("DELETE /api/properties/{id} by an anonymous caller is 401")
    void delete_anonymousCallerGets401() throws Exception {
        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isUnauthorized());

        verifyNothingDeleted();
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} by the owning landlord deletes the listing directly")
    void delete_owningLandlordDeletesDirectly() throws Exception {
        authenticateAs(owner);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isOk());

        verify(propertyService).deleteProperty(LISTING_ID);
        verifyNoInteractions(adminListingService);
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} by a platform admin goes through the audited admin path")
    void delete_adminDeletesThroughTheAuditedPath() throws Exception {
        authenticateAs(admin);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isOk());

        verify(adminListingService).deleteListing(admin, LISTING_ID, null);
        verify(propertyService, never()).deleteProperty(anyLong());
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} passes a platform admin's reason on to the audit log")
    void delete_adminReasonIsPassedOn() throws Exception {
        authenticateAs(admin);

        mockMvc.perform(delete(LISTING_URL).param("reason", "duplicate listing"))
                .andExpect(status().isOk());

        verify(adminListingService).deleteListing(admin, LISTING_ID, "duplicate listing");
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} by a platform admin also works on a listing that has no owner")
    void delete_adminSucceedsOnAListingWithoutOwner() throws Exception {
        listing.setOwner(null);
        authenticateAs(admin);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isOk());

        verify(adminListingService).deleteListing(admin, LISTING_ID, null);
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} by a landlord who is not the owner is 403")
    void delete_otherLandlordGets403() throws Exception {
        authenticateAs(otherLandlord);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isForbidden());

        verifyNothingDeleted();
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} by the owner who is no longer a landlord is 403")
    void delete_ownerWithoutLandlordRoleGets403() throws Exception {
        authenticateAs(formerOwner);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isForbidden());

        verifyNothingDeleted();
    }

    @Test
    @DisplayName("DELETE /api/properties/{id} on a listing with no owner is 403 for a landlord")
    void delete_listingWithoutOwnerGets403ForALandlord() throws Exception {
        listing.setOwner(null);
        authenticateAs(owner);

        mockMvc.perform(delete(LISTING_URL)).andExpect(status().isForbidden());

        verifyNothingDeleted();
    }

    // ── Detail: who can see a listing that is not published ─────────────────

    @ParameterizedTest(name = "{0} listing is visible to its owner")
    @ValueSource(strings = {"DRAFT", "UNDER_REVIEW"})
    @DisplayName("GET /api/properties/{id} shows a non-published listing to its owner")
    void detail_nonPublishedListingIsVisibleToItsOwner(String listingStatus) throws Exception {
        listing.setStatus(listingStatus);
        authenticateAs(owner);

        mockMvc.perform(get(LISTING_URL)).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "{0} listing is visible to its owner after they stop being a landlord")
    @ValueSource(strings = {"DRAFT", "UNDER_REVIEW"})
    @DisplayName("GET /api/properties/{id} checks ownership only, not the LANDLORD role")
    void detail_nonPublishedListingIsVisibleToAnOwnerWithoutTheLandlordRole(String listingStatus)
            throws Exception {
        listing.setStatus(listingStatus);
        authenticateAs(formerOwner);

        mockMvc.perform(get(LISTING_URL)).andExpect(status().isOk());
    }

    @ParameterizedTest(name = "{0} listing is hidden from {1}")
    @CsvSource({
            "DRAFT, anonymous",
            "DRAFT, other-landlord",
            "DRAFT, admin",
            "UNDER_REVIEW, anonymous",
            "UNDER_REVIEW, other-landlord",
            "UNDER_REVIEW, admin"
    })
    @DisplayName("GET /api/properties/{id} hides a non-published listing from everyone but its owner")
    void detail_nonPublishedListingIsHiddenFromEveryoneButItsOwner(String listingStatus, String caller)
            throws Exception {
        listing.setStatus(listingStatus);
        authenticateAs(callerFor(caller));

        mockMvc.perform(get(LISTING_URL)).andExpect(status().isNotFound());
    }

    @ParameterizedTest(name = "a DRAFT listing with no owner is hidden from {0}")
    @CsvSource({"anonymous", "owner", "admin"})
    @DisplayName("GET /api/properties/{id} hides a non-published listing that has no owner from everyone")
    void detail_nonPublishedListingWithoutOwnerIsHiddenFromEveryone(String caller) throws Exception {
        listing.setStatus("DRAFT");
        listing.setOwner(null);
        authenticateAs(callerFor(caller));

        mockMvc.perform(get(LISTING_URL)).andExpect(status().isNotFound());
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static User user(long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    /** Signs the caller in; a {@code null} caller leaves the request anonymous. */
    private void authenticateAs(User caller) {
        if (caller == null) {
            return;
        }
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
    }

    private User callerFor(String caller) {
        return switch (caller) {
            case "anonymous" -> null;
            case "owner" -> owner;
            case "other-landlord" -> otherLandlord;
            case "admin" -> admin;
            default -> throw new IllegalArgumentException("Unknown caller: " + caller);
        };
    }

    private ResultActions perform(String action) throws Exception {
        return switch (action) {
            case "confirm" -> mockMvc.perform(post(LISTING_URL + "/confirm"));
            case "verify-gps" -> mockMvc.perform(post(LISTING_URL + "/verify-gps")
                    .contentType(JSON)
                    .content("{\"latitude\":-1.2921,\"longitude\":36.8219}"));
            case "update" -> mockMvc.perform(put(LISTING_URL)
                    .contentType(JSON)
                    .content("{\"title\":\"Sunny Bedsitter\"}"));
            case "availability" -> mockMvc.perform(patch(LISTING_URL + "/availability")
                    .contentType(JSON)
                    .content("{\"available\":false}"));
            case "publish" -> mockMvc.perform(patch(LISTING_URL + "/publish"));
            default -> throw new IllegalArgumentException("Unknown action: " + action);
        };
    }

    private void stubSuccess(String action) {
        switch (action) {
            case "confirm" -> when(propertyService.confirmAvailability(LISTING_ID)).thenReturn(listing);
            case "update" -> when(propertyService.updateProperty(eq(LISTING_ID), any(Property.class)))
                    .thenReturn(listing);
            case "availability" -> when(propertyService.setAvailability(LISTING_ID, false)).thenReturn(listing);
            case "publish" -> when(propertyService.publishDraft(LISTING_ID)).thenReturn(listing);
            default -> throw new IllegalArgumentException("No success stub for: " + action);
        }
    }

    private void verifyChanged(String action) {
        switch (action) {
            case "confirm" -> verify(propertyService).confirmAvailability(LISTING_ID);
            case "update" -> verify(propertyService).updateProperty(eq(LISTING_ID), any(Property.class));
            case "availability" -> verify(propertyService).setAvailability(LISTING_ID, false);
            case "publish" -> verify(propertyService).publishDraft(LISTING_ID);
            default -> throw new IllegalArgumentException("No change check for: " + action);
        }
    }

    private void verifyNothingDeleted() {
        verify(propertyService, never()).deleteProperty(anyLong());
        verifyNoInteractions(adminListingService);
    }

    private void verifyNothingChanged(String action) {
        switch (action) {
            case "confirm" -> verify(propertyService, never()).confirmAvailability(anyLong());
            case "verify-gps" -> verify(propertyService, never()).verifyGpsLocation(anyLong(), any());
            case "update" -> verify(propertyService, never()).updateProperty(anyLong(), any(Property.class));
            case "availability" -> verify(propertyService, never()).setAvailability(anyLong(), anyBoolean());
            case "publish" -> verify(propertyService, never()).publishDraft(anyLong());
            default -> throw new IllegalArgumentException("Unknown action: " + action);
        }
    }
}
