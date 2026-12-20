package com.roost.controller;

import com.roost.exception.GlobalExceptionHandler;
import com.roost.model.Property;
import com.roost.model.Role;
import com.roost.model.User;
import com.roost.service.AdminListingService;
import com.roost.service.AdminUserService;
import com.roost.service.FirebasePushService;
import com.roost.service.PropertyService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.stream.Stream;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Characterisation tests: the platform-admin check that every
 * {@link AdminController} endpoint makes for itself today.
 *
 * <p>These tests record the current behaviour; they do not argue for it.
 * Each endpoint answers 401 to an anonymous caller and 403 ("Admin access
 * required") to anyone whose role is not {@code ADMIN}, a landlord as much as
 * a tenant, before it touches any service. The controller makes this check
 * itself, in addition to the URL-level rule in the security configuration;
 * standalone MockMvc exercises only the controller's own check.
 *
 * <p>When these checks move to a central authorisation service, every case
 * here must keep passing, or the change in behaviour must be a deliberate,
 * reviewed decision.
 */
class AdminControllerRoleGateTest {

    private static final String BASE = "/api/admin";
    private static final long LISTING_ID = 10L;
    private static final long USER_ID = 5L;
    private static final String JSON = "application/json";

    private PropertyService propertyService;
    private AdminUserService adminUserService;
    private AdminListingService adminListingService;
    private FirebasePushService firebasePushService;
    private MockMvc mockMvc;

    private User admin;
    private User landlord;
    private User tenant;
    private Property listing;

    @BeforeEach
    void setUp() {
        propertyService = mock(PropertyService.class);
        adminUserService = mock(AdminUserService.class);
        adminListingService = mock(AdminListingService.class);
        firebasePushService = mock(FirebasePushService.class);

        AdminController controller = new AdminController(
                propertyService, adminUserService, adminListingService, firebasePushService);

        mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new JacksonJsonHttpMessageConverter())
                .build();

        admin = user(99L, Role.ADMIN);
        landlord = user(1L, Role.LANDLORD);
        tenant = user(2L, Role.TENANT);

        listing = new Property();
        listing.setId(LISTING_ID);
        listing.setTitle("Sunny Bedsitter");
        listing.setOwner(landlord);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    /** Every endpoint of {@link AdminController}. */
    static Stream<String> allEndpoints() {
        return Stream.of(
                "pending-verifications", "pending-documents", "accept-documents",
                "approve-photos", "reject-photos", "flagged-listings", "reports",
                "hide", "dismiss-reports", "resolve-report",
                "user-enabled", "user-role", "user-locked");
    }

    @ParameterizedTest(name = "{0}: an anonymous caller gets 401")
    @MethodSource("allEndpoints")
    @DisplayName("every admin endpoint refuses an anonymous caller with 401")
    void anonymousCallerGets401(String endpoint) throws Exception {
        perform(endpoint)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("Unauthorized"));

        verifyNoServiceWasTouched();
    }

    @ParameterizedTest(name = "{0}: a tenant gets 403")
    @MethodSource("allEndpoints")
    @DisplayName("every admin endpoint refuses a tenant with 403")
    void tenantGets403(String endpoint) throws Exception {
        authenticateAs(tenant);

        perform(endpoint)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Admin access required"));

        verifyNoServiceWasTouched();
    }

    @ParameterizedTest(name = "{0}: a landlord gets 403")
    @MethodSource("allEndpoints")
    @DisplayName("every admin endpoint refuses a landlord with 403")
    void landlordGets403(String endpoint) throws Exception {
        authenticateAs(landlord);

        perform(endpoint)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("Admin access required"));

        verifyNoServiceWasTouched();
    }

    /**
     * The document and user-state endpoints already have admin-allowed tests in
     * {@code AdminControllerDocumentReviewTest} and {@code AdminControllerUserStateTest};
     * these are the ones that did not.
     */
    @ParameterizedTest(name = "{0}: an admin gets past the check and the service is called")
    @ValueSource(strings = {"pending-verifications", "approve-photos", "reject-photos", "flagged-listings",
            "reports", "hide", "dismiss-reports", "resolve-report"})
    @DisplayName("moderation endpoints accept a platform admin")
    void adminPassesTheCheck(String endpoint) throws Exception {
        authenticateAs(admin);
        when(adminListingService.approvePhotos(admin, LISTING_ID)).thenReturn(listing);
        when(adminListingService.rejectPhotos(admin, LISTING_ID, "blurry")).thenReturn(listing);
        when(adminListingService.hideListing(admin, LISTING_ID)).thenReturn(listing);
        when(adminListingService.dismissReports(admin, LISTING_ID)).thenReturn(listing);
        when(adminListingService.resolveReportedListing(admin, LISTING_ID, true)).thenReturn(listing);

        perform(endpoint).andExpect(status().isOk());

        switch (endpoint) {
            case "pending-verifications" -> verify(propertyService).getPendingPhotoReview();
            case "flagged-listings" -> verify(propertyService).getFlaggedForReview();
            case "reports" -> verify(propertyService).getReportsForProperty(LISTING_ID);
            case "approve-photos" -> verify(adminListingService).approvePhotos(admin, LISTING_ID);
            case "reject-photos" -> verify(adminListingService).rejectPhotos(admin, LISTING_ID, "blurry");
            case "hide" -> verify(adminListingService).hideListing(admin, LISTING_ID);
            case "dismiss-reports" -> verify(adminListingService).dismissReports(admin, LISTING_ID);
            case "resolve-report" -> verify(adminListingService).resolveReportedListing(admin, LISTING_ID, true);
            default -> throw new IllegalArgumentException("No call check for: " + endpoint);
        }
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private static User user(long id, Role role) {
        User user = new User();
        user.setId(id);
        user.setRole(role);
        return user;
    }

    private void authenticateAs(User caller) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(caller, null, caller.getAuthorities()));
    }

    private void verifyNoServiceWasTouched() {
        verifyNoInteractions(propertyService, adminUserService, adminListingService, firebasePushService);
    }

    private ResultActions perform(String endpoint) throws Exception {
        String listingPath = BASE + "/properties/" + LISTING_ID;
        String userPath = BASE + "/users/" + USER_ID;
        return switch (endpoint) {
            case "pending-verifications" -> mockMvc.perform(get(BASE + "/pending-verifications"));
            case "pending-documents" -> mockMvc.perform(get(BASE + "/pending-documents"));
            case "accept-documents" -> mockMvc.perform(post(listingPath + "/accept-documents"));
            case "approve-photos" -> mockMvc.perform(post(listingPath + "/approve-photos"));
            case "reject-photos" -> mockMvc.perform(post(listingPath + "/reject-photos")
                    .contentType(JSON).content("{\"reason\":\"blurry\"}"));
            case "flagged-listings" -> mockMvc.perform(get(BASE + "/flagged-listings"));
            case "reports" -> mockMvc.perform(get(listingPath + "/reports"));
            case "hide" -> mockMvc.perform(post(listingPath + "/hide"));
            case "dismiss-reports" -> mockMvc.perform(post(listingPath + "/dismiss-reports"));
            case "resolve-report" -> mockMvc.perform(post(listingPath + "/resolve-report")
                    .contentType(JSON).content("{\"restore\":true}"));
            case "user-enabled" -> mockMvc.perform(patch(userPath + "/enabled")
                    .contentType(JSON).content("{\"enabled\":false}"));
            case "user-role" -> mockMvc.perform(patch(userPath + "/role")
                    .contentType(JSON).content("{\"role\":\"LANDLORD\"}"));
            case "user-locked" -> mockMvc.perform(patch(userPath + "/locked")
                    .contentType(JSON).content("{\"locked\":true}"));
            default -> throw new IllegalArgumentException("Unknown endpoint: " + endpoint);
        };
    }
}
